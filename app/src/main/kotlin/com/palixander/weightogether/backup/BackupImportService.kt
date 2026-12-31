package com.palixander.weightogether.backup

import androidx.room.withTransaction
import com.palixander.weightogether.data.AccountEntity
import com.palixander.weightogether.data.AppDatabase
import com.palixander.weightogether.data.AppStateEntity
import com.palixander.weightogether.data.BackupImportCheckpointEntity
import com.palixander.weightogether.data.MeasurementEntity
import com.palixander.weightogether.data.PetEntity
import com.palixander.weightogether.data.PetMeasurementEntity
import com.palixander.weightogether.data.PortableProfileSettings
import com.palixander.weightogether.data.ProfilePhotoMutation
import com.palixander.weightogether.data.ProfilePhotoReferenceCoordinator
import com.palixander.weightogether.data.ProfileStore
import com.palixander.weightogether.data.RatingHeightOrigin
import com.palixander.weightogether.data.VersionedPortableProfileSettings
import com.palixander.weightogether.data.WeighingReminderOwnerType
import com.palixander.weightogether.data.WeighingReminderRuntimeEntity
import com.palixander.weightogether.data.WeighingReminderScheduleEntity
import com.palixander.weightogether.core.breedreference.BreedReferenceSnapshot
import com.palixander.weightogether.core.breedreference.BreedReferenceSnapshotLoadResult
import com.palixander.weightogether.core.breed.BreedCatalog
import com.palixander.weightogether.core.breed.BreedSpecies
import com.palixander.weightogether.core.breed.canonicalBreedId
import com.palixander.weightogether.domain.PetSpecies
import com.palixander.weightogether.domain.normalizeMeasurementComment
import com.palixander.weightogether.worker.ExternalSyncOperationSerializer
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.palixander.weightogether.profile.ProfilePhotoOwner
import com.palixander.weightogether.profile.ProfilePhotoOwnerType
import com.palixander.weightogether.profile.ProfilePhotoStore
import java.io.InputStream
import java.io.PushbackInputStream
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlinx.coroutines.CancellationException

const val MAX_BACKUP_BYTES: Int = 32 * 1024 * 1024

enum class BackupImportMode { MERGE, REPLACE }

sealed interface BackupImportConflict {
    data class AccountId(val id: String) : BackupImportConflict
    data class AccountName(val normalizedName: String) : BackupImportConflict
    data class MeasurementId(val id: String) : BackupImportConflict
    data class MeasurementFingerprint(val fingerprint: String) : BackupImportConflict
    data class MeasurementSourcePendingId(val sourcePendingId: String) : BackupImportConflict
    data class MeasurementDeduplicationHash(val hash: String) : BackupImportConflict
    data class PetId(val id: String) : BackupImportConflict
    data class PetName(val normalizedName: String) : BackupImportConflict
    data class PetMeasurementId(val id: String) : BackupImportConflict
    data class ReminderScheduleId(val id: String) : BackupImportConflict
    data class ReminderScheduleSemantic(val ownerType: WeighingReminderOwnerType, val ownerId: String) : BackupImportConflict
}

class BackupImportConflicts(val conflicts: List<BackupImportConflict>) :
    BackupException("Backup conflicts with local data: ${conflicts.joinToString()}")

class BackupPreviewStale(val refreshedPreview: BackupImportPreview) :
    BackupException("Backup preview is stale")

data class BackupImportCounts(
    val accountsAdded: Int,
    val accountsSkipped: Int,
    val accountsReplaced: Int,
    val measurementsAdded: Int,
    val measurementsSkipped: Int,
    val measurementsReplaced: Int,
    val petsAdded: Int = 0,
    val petsSkipped: Int = 0,
    val petsReplaced: Int = 0,
    val petMeasurementsAdded: Int = 0,
    val petMeasurementsSkipped: Int = 0,
    val petMeasurementsReplaced: Int = 0,
    val reminderSchedulesAdded: Int = 0,
    val reminderSchedulesSkipped: Int = 0,
    val reminderSchedulesReplaced: Int = 0,
)

data class BackupImportPreview(
    val mode: BackupImportMode,
    val counts: BackupImportCounts,
    val result: BackupDatabaseSnapshot,
    val settings: PortableProfileSettings,
    val sourceDocument: BackupDocumentV1,
    val baselineToken: BackupImportBaselineToken,
    val source: BackupImportSource? = null,
)

data class BackupImportBaselineToken(
    val database: BackupDatabaseSnapshot,
    val settings: PortableProfileSettings,
    val settingsRevision: Long,
)

interface BackupImportGateway {
    suspend fun stage(preview: BackupImportPreview)

    suspend fun pendingRecovery(): BackupImportRecovery?

    suspend fun complete()
}

data class BackupImportRecovery(
    val operationId: String,
    val settings: PortableProfileSettings,
    val sweepNeeded: Boolean,
)

class RoomBackupImportGateway internal constructor(
    private val database: AppDatabase,
    private val settingsSnapshot: () -> VersionedPortableProfileSettings,
    private val importService: BackupImportService = BackupImportService(),
    private val checkpointCodec: BackupImportCheckpointCodec = BackupImportCheckpointCodec(),
    private val photoReferences: ProfilePhotoReferenceCoordinator =
        ProfilePhotoReferenceCoordinator(database),
    private val photoStore: ProfilePhotoStore? = null,
) : BackupImportGateway {
    override suspend fun stage(preview: BackupImportPreview) = withContext(NonCancellable) {
        preview.source?.requireOpen()
        val installed = linkedMapOf<ProfilePhotoOwner, String>()
        var committed = false
        try {
            val incomingOwners = buildSet {
                val existingAccounts = preview.baselineToken.database.accounts.mapTo(hashSetOf()) { it.id }
                val existingPets = preview.baselineToken.database.pets.mapTo(hashSetOf()) { it.id }
                preview.result.accounts.filter { preview.mode == BackupImportMode.REPLACE || it.id !in existingAccounts }
                    .forEach { add(ProfilePhotoOwner(ProfilePhotoOwnerType.ACCOUNT, it.id)) }
                preview.result.pets.filter { preview.mode == BackupImportMode.REPLACE || it.id !in existingPets }
                    .forEach { add(ProfilePhotoOwner(ProfilePhotoOwnerType.PET, it.id)) }
            }
            preview.source?.photos?.filterKeys { it in incomingOwners }?.forEach { (owner, file) ->
                val store = photoStore ?: throw BackupException.Invalid("photos", "photo storage unavailable")
                installed[owner] = store.importBackupPhoto(owner, file)
            }
            photoReferences.mutate(installed.values.toSet()) {
                val removed = database.withTransaction {
                    val removed = if (preview.mode == BackupImportMode.REPLACE) buildSet {
                        database.accountDao().getAll().mapNotNullTo(this) { it.photoPath }
                        database.petDao().getAllPetsForBackup().mapNotNullTo(this) { it.photoPath }
                    } else emptySet()
                    importWithinTransaction(preview, installed)
                    removed
                }
                committed = true
                // Files and Room references are durable before disposing preview bytes. If process
                // death interrupts settings, the existing checkpoint resumes without the archive.
                preview.source?.close()
                ProfilePhotoMutation(Unit, removed)
            }
        } finally {
            // A failed/stale transaction owns no new files. Recheck Room before cleanup in case a
            // storage failure made the commit outcome uncertain. Successful imports do not enqueue
            // their still-referenced photos for repeated cleanup on every subsequent profile edit.
            if (!committed) {
                photoReferences.mutate(emptySet()) { ProfilePhotoMutation(Unit, installed.values.toSet()) }
            }
        }
    }

    private suspend fun importWithinTransaction(
        preview: BackupImportPreview,
        installed: Map<ProfilePhotoOwner, String>,
    ): Unit =
        database.withTransaction {
        val currentDatabase = BackupDatabaseSnapshot(
            accounts = database.accountDao().getAll(),
            appState = database.appStateDao().get() ?: AppStateEntity(),
            measurements = database.measurementDao().getAllForBackup(),
            pets = database.petDao().getAllPetsForBackup(),
            petMeasurements = database.petDao().getAllMeasurementsForBackup(),
            reminderSchedules = database.weighingReminderDao().getAll(),
        )
        val currentSettings = settingsSnapshot()
        val refreshed = importService.preview(
            preview.sourceDocument,
            currentDatabase,
            currentSettings,
            preview.mode,
        ).copy(source = preview.source)
        if (preview.baselineToken != refreshed.baselineToken ||
            preview.counts != refreshed.counts ||
            preview.result != refreshed.result ||
            preview.settings != refreshed.settings
        ) {
            throw BackupPreviewStale(refreshed)
        }
        val result = preview.result.copy(
            accounts = preview.result.accounts.map { account ->
                installed[ProfilePhotoOwner(ProfilePhotoOwnerType.ACCOUNT, account.id)]?.let { account.copy(photoPath = it) } ?: account
            },
            pets = preview.result.pets.map { pet ->
                installed[ProfilePhotoOwner(ProfilePhotoOwnerType.PET, pet.id)]?.let { pet.copy(photoPath = it) } ?: pet
            },
        )
        val photoCleanupPaths = buildSet {
            database.backupImportCheckpointDao().get()?.takeIf { checkpointCodec.decodeRecovery(it) != null }?.let { previous ->
                addAll(checkpointCodec.decodePhotoCleanupPaths(previous))
            }
            if (preview.mode == BackupImportMode.REPLACE) {
                currentDatabase.accounts.mapNotNullTo(this) { it.photoPath }
                currentDatabase.pets.mapNotNullTo(this) { it.photoPath }
            }
        }
        database.backupImportCheckpointDao().replace(
            BackupImportCheckpointEntity(
                operationId = UUID.randomUUID().toString(),
                sweepNeeded = true.toString(),
                targetSettingsJson = checkpointCodec.encodeSettings(preview.settings, photoCleanupPaths),
            ),
        )
        when (preview.mode) {
            BackupImportMode.MERGE -> {
                database.accountDao().insertAll(result.accounts)
                database.measurementDao().insertAll(result.measurements)
                database.petDao().insertPets(result.pets)
                database.petDao().insertMeasurements(result.petMeasurements)
                database.appStateDao().replace(result.appState)
                val existingIds = currentDatabase.reminderSchedules.mapTo(hashSetOf()) { it.id }
                result.reminderSchedules.filterNot { it.id in existingIds }.forEach { schedule ->
                    check(database.weighingReminderDao().insert(schedule) != -1L)
                    database.weighingReminderDao().insertRuntime(WeighingReminderRuntimeEntity(schedule.id))
                }
            }
            BackupImportMode.REPLACE -> {
                database.weighingReminderDao().deleteAll()
                database.pendingMeasurementDao().deleteAll()
                database.pendingMeasurementDao().deleteAllTombstones()
                database.measurementDao().deleteAll()
                database.petDao().deleteAllMeasurements()
                database.petDao().deleteAllPets()
                database.accountDao().deleteAll()
                database.accountDao().insertAll(result.accounts)
                database.appStateDao().replace(result.appState)
                database.measurementDao().insertAll(result.measurements)
                database.petDao().insertPets(result.pets)
                database.petDao().insertMeasurements(result.petMeasurements)
                database.weighingReminderDao().insertAll(result.reminderSchedules)
                result.reminderSchedules.forEach { schedule ->
                    database.weighingReminderDao().insertRuntime(WeighingReminderRuntimeEntity(schedule.id))
                }
            }
        }
        Unit
    }

    override suspend fun pendingRecovery(): BackupImportRecovery? =
        database.backupImportCheckpointDao().get()?.let(checkpointCodec::decodeRecovery)

    override suspend fun complete() {
        val checkpoint = checkNotNull(database.backupImportCheckpointDao().get()) {
            "Backup import checkpoint disappeared before cleanup"
        }
        // Persisted in the same transaction as replacement. On restart, retry old-photo cleanup
        // before removing the checkpoint; recheck references to preserve any subsequently reused file.
        photoReferences.mutate(emptySet()) {
            ProfilePhotoMutation(Unit, checkpointCodec.decodePhotoCleanupPaths(checkpoint))
        }
        check(database.backupImportCheckpointDao().delete() == 1) {
            "Backup import checkpoint disappeared before cleanup"
        }
    }
}

internal class BackupImportCheckpointCodec(private val gson: Gson = Gson()) {
    fun encodeSettings(value: PortableProfileSettings, photoCleanupPaths: Set<String> = emptySet()): String {
        val json = gson.toJsonTree(value).asJsonObject
        if (photoCleanupPaths.isNotEmpty()) json.add("backupPhotoCleanupPaths", gson.toJsonTree(photoCleanupPaths.sorted()))
        return gson.toJson(json)
    }

    fun decodePhotoCleanupPaths(checkpoint: BackupImportCheckpointEntity): Set<String> {
        // Historical rollback layouts have no photo journal and may have an unrelated target value.
        if (checkpoint.phase != BackupImportCheckpointEntity.PHASE_TARGET_APPLIED || !checkpoint.operationId.isUuid()) {
            return emptySet()
        }
        val json = JsonParser.parseString(checkpoint.targetSettingsJson).asJsonObject
        val paths = json.get("backupPhotoCleanupPaths") ?: return emptySet()
        require(paths.isJsonArray) { "Invalid backup photo cleanup checkpoint" }
        return paths.asJsonArray.mapTo(linkedSetOf()) { path ->
            require(path.isJsonPrimitive && path.asJsonPrimitive.isString) { "Invalid backup photo cleanup path" }
            path.asString.also { com.palixander.weightogether.domain.validateManagedProfilePhotoPath(it) }
        }
    }

    fun decodeSettings(value: String): PortableProfileSettings =
        gson.fromJson(value, PortableProfileSettings::class.java)

    /**
     * Version 7 shipped two checkpoint layouts using the same physical Room columns. The old
     * layout stored a full rollback JSON document in [BackupImportCheckpointEntity.operationId]
     * and the previous settings JSON in [BackupImportCheckpointEntity.sweepNeeded]. New rows use
     * a UUID and a literal boolean in those columns. Keep this decoder while version 7 databases
     * can contain a checkpoint written by either layout.
     *
     * An unrecognizable row is deliberately left in place. Startup treats it as no actionable
     * recovery instead of crashing or guessing which settings to apply; a later compatible build
     * can retry it, and a newly staged import can atomically replace it.
     */
    fun decodeRecovery(checkpoint: BackupImportCheckpointEntity): BackupImportRecovery? =
        when (checkpoint.phase) {
            BackupImportCheckpointEntity.PHASE_TARGET_APPLIED -> {
                if (checkpoint.operationId.isUuid()) {
                    val sweepNeeded = checkpoint.sweepNeeded.toCheckpointBoolean()
                        ?: return null
                    decodeSettingsSafely(checkpoint.targetSettingsJson)?.let { settings ->
                        BackupImportRecovery(checkpoint.operationId, settings, sweepNeeded)
                    }
                } else if (checkpoint.operationId.isLegacyRollbackJson()) {
                    decodeSettingsSafely(checkpoint.targetSettingsJson)?.let { settings ->
                        BackupImportRecovery(LEGACY_OPERATION_ID, settings, true)
                    }
                } else {
                    null
                }
            }
            BackupImportCheckpointEntity.PHASE_ROLLBACK_APPLIED ->
                if (checkpoint.operationId.isLegacyRollbackJson()) {
                    decodeSettingsSafely(checkpoint.sweepNeeded)?.let { settings ->
                        BackupImportRecovery(LEGACY_OPERATION_ID, settings, false)
                    }
                } else {
                    null
                }
            else -> null
        }

    private fun decodeSettingsSafely(value: String): PortableProfileSettings? = runCatching {
        val json = JsonParser.parseString(value)
        if (!json.isJsonObject || !json.asJsonObject.isPortableSettingsJson()) return null
        gson.fromJson(json, PortableProfileSettings::class.java)
    }.getOrNull()

    private fun JsonObject.isPortableSettingsJson(): Boolean {
        val reliability = get("reliabilityMode") ?: return false
        if (!reliability.isJsonPrimitive || !reliability.asJsonPrimitive.isBoolean) return false
        return optionalString("scaleAddress") &&
            optionalString("scaleName") &&
            optionalStringArray("selectedChartMetricKeys") &&
            optionalStringArray("homeKgChartSeriesKeys") &&
            optionalStringArray("backupPhotoCleanupPaths")
    }

    private fun JsonObject.optionalString(name: String): Boolean =
        get(name)?.let { it.isJsonNull || it.isJsonPrimitive && it.asJsonPrimitive.isString } ?: true

    private fun JsonObject.optionalStringArray(name: String): Boolean = get(name)?.let { value ->
        value.isJsonNull || value.isJsonArray && value.asJsonArray.all {
            it.isJsonPrimitive && it.asJsonPrimitive.isString
        }
    } ?: true

    private fun String.isUuid(): Boolean = runCatching {
        UUID.fromString(this).toString() == lowercase()
    }.getOrDefault(false)

    private fun String.toCheckpointBoolean(): Boolean? = when (this) {
        "true" -> true
        "false" -> false
        else -> null
    }

    private fun String.isLegacyRollbackJson(): Boolean = runCatching {
        val value = JsonParser.parseString(this)
        value.isJsonObject && value.asJsonObject.let { rollback ->
            rollback.get("accounts")?.isJsonArray == true &&
                rollback.get("appState")?.isJsonObject == true &&
                rollback.get("measurements")?.isJsonArray == true &&
                rollback.get("pendingMeasurements")?.isJsonArray == true &&
                rollback.get("tombstones")?.isJsonArray == true
        }
    }.getOrDefault(false)

    private companion object {
        const val LEGACY_OPERATION_ID = "legacy-v7"
    }
}

fun interface PortableSettingsWriter {
    fun apply(settings: PortableProfileSettings)
}

fun interface BackupImportSuccessHook {
    suspend fun onImportSucceeded(preview: BackupImportPreview)
}

/** Runs after the database, portable settings, and recovery checkpoint are fully committed. */
fun interface BackupImportCompletionHook {
    suspend fun onImportCompleted()
}

sealed interface BackupImportApplyResult {
    val counts: BackupImportCounts
    val mode: BackupImportMode

    data class Completed(
        override val counts: BackupImportCounts,
        override val mode: BackupImportMode,
    ) : BackupImportApplyResult

    /** The database is committed and startup recovery will retry settings and post-commit reconcile. */
    data class CompletedPendingRecovery(
        override val counts: BackupImportCounts,
        override val mode: BackupImportMode,
        val settingsFailure: Exception,
    ) : BackupImportApplyResult
}

class BackupImportApplier(
    private val gateway: BackupImportGateway,
    private val settingsWriter: PortableSettingsWriter,
    private val operations: ExternalSyncOperationSerializer = ExternalSyncOperationSerializer(),
    private val successHooks: List<BackupImportSuccessHook> = emptyList(),
    private val completionHooks: List<BackupImportCompletionHook> = emptyList(),
) {
    suspend fun apply(preview: BackupImportPreview): BackupImportApplyResult {
        var pendingRecovery: Exception? = null
        operations.runExclusive {
            gateway.stage(preview)
            try {
                settingsWriter.apply(preview.settings)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (settingsFailure: Exception) {
                pendingRecovery = settingsFailure
            }
        }
        if (pendingRecovery == null) {
            try {
                runCompletionHooks()
                operations.runExclusive { gateway.complete() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (reconcileFailure: Exception) {
                pendingRecovery = reconcileFailure
            }
        }
        pendingRecovery?.let {
            return BackupImportApplyResult.CompletedPendingRecovery(
                preview.counts,
                preview.mode,
                it,
            )
        }
        // The import is complete once settings and all recoverable post-commit reconciliation
        // have succeeded and the checkpoint has been removed. Observers remain best effort.
        successHooks.forEach { hook ->
            try {
                hook.onImportSucceeded(preview)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Post-commit observers cannot change the durable import outcome.
            }
        }
        return BackupImportApplyResult.Completed(preview.counts, preview.mode)
    }

    suspend fun recoverPendingImport() {
        val recovery = operations.runExclusive {
            gateway.pendingRecovery()?.also { settingsWriter.apply(it.settings) }
        }
        if (recovery != null && recovery.sweepNeeded) runCompletionHooks()
        if (recovery != null) operations.runExclusive { gateway.complete() }
    }

    private suspend fun runCompletionHooks() = completionHooks.forEach { it.onImportCompleted() }
}

fun ProfileStore.asPortableSettingsWriter(): PortableSettingsWriter =
    PortableSettingsWriter(this::applyPortableSettingsWithinExclusiveOperation)

class BackupImportService(
    private val codec: BackupJsonCodec = BackupJsonCodec(),
    private val byteLimit: Int = MAX_BACKUP_BYTES,
    private val breedSnapshotResult: BreedReferenceSnapshotLoadResult =
        BreedReferenceSnapshot.bundledOrUnavailable(),
    private val archiveCodec: BackupArchiveCodec? = null,
) {
    init { require(byteLimit > 0) }

    fun read(input: InputStream): BackupDocumentV1 = codec.decode(readBackupJson(input, byteLimit))

    /** Content detection complements the UI's extension allowlist; filenames are never trusted. */
    fun readSource(input: InputStream): BackupImportSource {
        val source = PushbackInputStream(input, 4)
        val header = ByteArray(4)
        var size = 0
        while (size < header.size) {
            val count = source.read(header, size, header.size - size)
            if (count < 0) break
            size += count
        }
        source.unread(header, 0, size)
        return if (size >= 2 && header[0] == 0x50.toByte() && header[1] == 0x4b.toByte()) {
            (archiveCodec ?: throw BackupException.Invalid("archive", "archive storage unavailable")).read(source)
        } else {
            BackupImportSource(read(source))
        }
    }

    fun preview(
        source: BackupImportSource,
        current: BackupDatabaseSnapshot,
        currentSettings: VersionedPortableProfileSettings,
        mode: BackupImportMode,
    ): BackupImportPreview {
        source.requireOpen()
        return preview(source.document, current, currentSettings, mode).copy(source = source)
    }

    fun preview(
        input: InputStream,
        current: BackupDatabaseSnapshot,
        currentSettings: PortableProfileSettings,
        mode: BackupImportMode,
    ): BackupImportPreview = preview(read(input), current, currentSettings, mode)

    fun preview(
        document: BackupDocumentV1,
        current: BackupDatabaseSnapshot,
        currentSettings: PortableProfileSettings,
        mode: BackupImportMode,
    ): BackupImportPreview = preview(
        document,
        current,
        VersionedPortableProfileSettings(currentSettings, 0L),
        mode,
    )

    fun preview(
        document: BackupDocumentV1,
        current: BackupDatabaseSnapshot,
        currentSettings: VersionedPortableProfileSettings,
        mode: BackupImportMode,
    ): BackupImportPreview {
        // Callers may supply a model directly instead of going through read(); apply the same
        // shape-independent semantic validation before constructing a database snapshot.
        val validatedDocument = codec.decode(codec.encode(document))
        val baseline = BackupImportBaselineToken(
            current,
            currentSettings.settings,
            currentSettings.revision,
        )
        return when (mode) {
            BackupImportMode.REPLACE -> replace(validatedDocument, current, baseline)
            BackupImportMode.MERGE -> merge(validatedDocument, current, currentSettings.settings, baseline)
        }
    }

    private fun replace(
        document: BackupDocumentV1,
        current: BackupDatabaseSnapshot,
        baseline: BackupImportBaselineToken,
    ): BackupImportPreview {
        val result = document.toSnapshot(breedSnapshotResult)
        return BackupImportPreview(
            BackupImportMode.REPLACE,
            BackupImportCounts(
                accountsAdded = result.accounts.size,
                accountsSkipped = 0,
                accountsReplaced = current.accounts.size,
                measurementsAdded = result.measurements.size,
                measurementsSkipped = 0,
                measurementsReplaced = current.measurements.size,
                petsAdded = result.pets.size,
                petsSkipped = 0,
                petsReplaced = current.pets.size,
                petMeasurementsAdded = result.petMeasurements.size,
                petMeasurementsSkipped = 0,
                petMeasurementsReplaced = current.petMeasurements.size,
                reminderSchedulesAdded = result.reminderSchedules.size,
                reminderSchedulesSkipped = 0,
                reminderSchedulesReplaced = current.reminderSchedules.size,
            ),
            result,
            document.settings.toSettings(),
            document,
            baseline,
        )
    }

    private fun merge(
        document: BackupDocumentV1,
        current: BackupDatabaseSnapshot,
        currentSettings: PortableProfileSettings,
        baseline: BackupImportBaselineToken,
    ): BackupImportPreview {
        val incoming = document.toSnapshot(breedSnapshotResult)
        val conflicts = mutableListOf<BackupImportConflict>()
        val existingAccountsById = current.accounts.associateBy { it.id }
        val existingAccountsByName = current.accounts.associateBy { it.normalizedName }
        val accountIdMapping = mutableMapOf<String, String>()
        val accountsToAdd = incoming.accounts.filter { account ->
            val byId = existingAccountsById[account.id]
            val byName = existingAccountsByName[account.normalizedName]
            if (byId != null && byName != null && byId.id != byName.id) {
                conflicts += BackupImportConflict.AccountId(account.id)
                conflicts += BackupImportConflict.AccountName(account.normalizedName)
                // Keep validation deterministic; the accumulated ambiguity is rejected below.
                accountIdMapping[account.id] = account.id
                false
            } else {
                val matched = byId ?: byName
                accountIdMapping[account.id] = matched?.id ?: account.id
                matched == null
            }
        }
        val remappedMeasurements = incoming.measurements.map { measurement ->
            measurement.copy(accountId = accountIdMapping.getValue(measurement.accountId))
        }
        val byId = current.measurements.associateBy { it.id }
        val byFingerprint = current.measurements.associateBy { it.fingerprint }
        val bySourcePendingId = current.measurements.mapNotNull { value ->
            value.sourcePendingId?.let { it to value }
        }.toMap()
        val byHash = current.measurements.mapNotNull { value -> value.deduplicationHash?.let { it to value } }.toMap()
        val measurementsToAdd = remappedMeasurements.filter { measurement ->
            val matches = listOfNotNull(
                byId[measurement.id]?.let { BackupImportConflict.MeasurementId(measurement.id) to it },
                byFingerprint[measurement.fingerprint]?.let { BackupImportConflict.MeasurementFingerprint(measurement.fingerprint) to it },
                measurement.sourcePendingId?.let { sourcePendingId ->
                    bySourcePendingId[sourcePendingId]?.let {
                        BackupImportConflict.MeasurementSourcePendingId(sourcePendingId) to it
                    }
                },
                measurement.deduplicationHash?.let { hash -> byHash[hash]?.let { BackupImportConflict.MeasurementDeduplicationHash(hash) to it } },
            )
            val matchedIds = matches.map { it.second.id }.distinct()
            if (matchedIds.size > 1) conflicts += matches.map { it.first }
            matches.isEmpty()
        }
        val existingPetsById = current.pets.associateBy { it.id }
        val existingPetsByName = current.pets.associateBy { it.normalizedName }
        val petIdMapping = mutableMapOf<String, String>()
        val petsToAdd = incoming.pets.filter { pet ->
            val byPetId = existingPetsById[pet.id]
            val byName = existingPetsByName[pet.normalizedName]
            if (byPetId != null && byName != null && byPetId.id != byName.id) {
                conflicts += BackupImportConflict.PetId(pet.id)
                conflicts += BackupImportConflict.PetName(pet.normalizedName)
                // Keep validation deterministic; the accumulated ambiguity is rejected below.
                petIdMapping[pet.id] = pet.id
                false
            } else {
                val matched = byPetId ?: byName
                petIdMapping[pet.id] = matched?.id ?: pet.id
                matched == null
            }
        }
        val remappedPetMeasurements = incoming.petMeasurements.map { measurement ->
            measurement.copy(petId = petIdMapping.getValue(measurement.petId))
        }
        val existingPetMeasurementsById = current.petMeasurements.associateBy { it.id }
        val petMeasurementsToAdd = remappedPetMeasurements.filter { measurement ->
            val existing = existingPetMeasurementsById[measurement.id]
            existing == null
        }
        val remappedSchedules = incoming.reminderSchedules.map { schedule ->
            schedule.copy(
                ownerId = when (schedule.ownerType) {
                    WeighingReminderOwnerType.ACCOUNT -> accountIdMapping.getValue(schedule.ownerId)
                    WeighingReminderOwnerType.PET -> petIdMapping.getValue(schedule.ownerId)
                },
            )
        }
        val existingSchedulesById = current.reminderSchedules.associateBy { it.id }
        val existingSchedulesBySemantic = current.reminderSchedules.associateBy { it.semanticKey() }
        val remappedScheduleIdsBySemantic = mutableMapOf<String, String>()
        val schedulesToAdd = remappedSchedules.filter { schedule ->
            val previousImportedId = remappedScheduleIdsBySemantic.putIfAbsent(schedule.semanticKey(), schedule.id)
            if (previousImportedId != null && previousImportedId != schedule.id) {
                conflicts += BackupImportConflict.ReminderScheduleSemantic(schedule.ownerType, schedule.ownerId)
                return@filter false
            }
            val byScheduleId = existingSchedulesById[schedule.id]
            val bySemantic = existingSchedulesBySemantic[schedule.semanticKey()]
            when {
                byScheduleId != null && bySemantic != null && byScheduleId.id != bySemantic.id -> {
                    conflicts += BackupImportConflict.ReminderScheduleId(schedule.id)
                    conflicts += BackupImportConflict.ReminderScheduleSemantic(schedule.ownerType, schedule.ownerId)
                    false
                }
                byScheduleId != null && byScheduleId.semanticKey() != schedule.semanticKey() -> {
                    conflicts += BackupImportConflict.ReminderScheduleId(schedule.id)
                    false
                }
                else -> byScheduleId == null && bySemantic == null
            }
        }
        if (conflicts.isNotEmpty()) throw BackupImportConflicts(conflicts.distinct())
        val result = BackupDatabaseSnapshot(
            accounts = current.accounts + accountsToAdd,
            appState = current.appState.copy(
                primaryAccountId = current.appState.primaryAccountId
                    ?: incoming.appState.primaryAccountId?.let(accountIdMapping::getValue),
            ),
            measurements = current.measurements + measurementsToAdd,
            pets = current.pets + petsToAdd,
            petMeasurements = current.petMeasurements + petMeasurementsToAdd,
            reminderSchedules = current.reminderSchedules + schedulesToAdd,
        )
        val importedSettings = document.settings.toSettings()
        return BackupImportPreview(
            BackupImportMode.MERGE,
            BackupImportCounts(
                accountsToAdd.size, incoming.accounts.size - accountsToAdd.size, 0,
                measurementsToAdd.size, incoming.measurements.size - measurementsToAdd.size, 0,
                petsToAdd.size, incoming.pets.size - petsToAdd.size, 0,
                petMeasurementsToAdd.size,
                incoming.petMeasurements.size - petMeasurementsToAdd.size,
                0,
                schedulesToAdd.size,
                incoming.reminderSchedules.size - schedulesToAdd.size,
                0,
            ),
            result,
            PortableProfileSettings(
                scaleAddress = currentSettings.scaleAddress ?: importedSettings.scaleAddress,
                scaleName = currentSettings.scaleName ?: importedSettings.scaleName,
                reliabilityMode = currentSettings.reliabilityMode,
                selectedChartMetricKeys = currentSettings.selectedChartMetricKeys ?: importedSettings.selectedChartMetricKeys,
                homeKgChartSeriesKeys = currentSettings.homeKgChartSeriesKeys ?: importedSettings.homeKgChartSeriesKeys,
            ),
            document,
            baseline,
        )
    }
}

private fun BackupDocumentV1.toSnapshot(
    breedSnapshotResult: BreedReferenceSnapshotLoadResult,
): BackupDatabaseSnapshot {
    val importedAccountsById = accounts.associateBy { it.id }
    return BackupDatabaseSnapshot(
    accounts = accounts.map { account ->
        AccountEntity(account.id, account.displayName, account.normalizedName, account.profile.heightCm,
            account.profile.birthDateEpochDay, account.profile.sex?.name, account.profile.complete,
            account.createdAtEpochMillis, account.updatedAtEpochMillis)
    },
    appState = AppStateEntity(primaryAccountId = appState.primaryAccountId,
        weightDeltaKg = appState.weightDeltaKg, ignoreUnknownMeasurements = appState.ignoreUnknownMeasurements),
    measurements = measurements.map { measurement ->
        val legacyOwnerHeight = if (schemaVersion < BACKUP_SCHEMA_VERSION_V3) {
            val owner = importedAccountsById[measurement.accountId]
                ?: throw BackupException.MissingAccount(measurement.accountId)
            owner.profile.heightCm
        } else {
            null
        }
        measurement.toEntity(
            ratingHeightCm = if (schemaVersion < BACKUP_SCHEMA_VERSION_V3) legacyOwnerHeight else measurement.ratingHeightCm,
            ratingHeightOrigin = if (schemaVersion < BACKUP_SCHEMA_VERSION_V3) {
                RatingHeightOrigin.RESTORED_CURRENT_ACCOUNT
            } else {
                requireNotNull(measurement.ratingHeightOrigin)
            },
        )
    },
    pets = pets.map {
        PetEntity(it.id, it.displayName, it.normalizedName, it.species, it.createdAtEpochMillis, it.updatedAtEpochMillis,
            it.sex, normalizeImportedBreedId(it.species, it.breedId, breedSnapshotResult), it.birthYear, it.birthMonth, it.birthDay,
            it.dogAdultWeightCategory, heightCm = it.heightCm)
    },
    petMeasurements = petMeasurements.map {
        PetMeasurementEntity(it.id, it.petId, it.measuredAtEpochSecond, it.firstWeightKg, it.secondWeightKg,
            it.petWeightKg, it.origin, it.isManuallyEdited, normalizeMeasurementComment(it.comment))
    },
    reminderSchedules = reminderSchedules.map {
        WeighingReminderScheduleEntity(
            it.id, it.ownerType, it.ownerId, it.minuteOfDay, it.weekdaysMask, it.importance,
            it.enabled, it.createdAtEpochMillis, it.updatedAtEpochMillis, it.alarmSoundUri,
        )
    },
    )
}

private fun WeighingReminderScheduleEntity.semanticKey(): String =
    "$ownerType:$ownerId:$minuteOfDay:$weekdaysMask:$importance"

private fun normalizeImportedBreedId(
    species: PetSpecies,
    breedId: String?,
    snapshotResult: BreedReferenceSnapshotLoadResult,
): String? {
    if (breedId == null) return null
    val canonicalId = canonicalBreedId(breedId)
    if (species == PetSpecies.CAT) {
        val known = BreedCatalog.bundled().findById(canonicalId)
        return if (known == null || known.species == BreedSpecies.CAT) canonicalId else breedId
    }
    if (species != PetSpecies.DOG) return canonicalId
    val snapshot = (snapshotResult as? BreedReferenceSnapshotLoadResult.Available)?.snapshot
        ?: return canonicalId
    return snapshot.breed(canonicalId)?.breedId ?: canonicalId
}

private fun BackupSettingsV1.toSettings() = PortableProfileSettings(
    scaleAddress, scaleName, reliabilityMode, selectedChartMetricKeys?.toSet(), homeKgChartSeriesKeys?.toSet(),
)

private fun BackupMeasurementV1.toEntity(
    ratingHeightCm: Double?,
    ratingHeightOrigin: RatingHeightOrigin,
) = MeasurementEntity(
    id = id,
    fingerprint = fingerprint,
    measurementType = measurementType,
    deviceAddress = deviceAddress,
    measuredAtEpochSecond = measuredAtEpochSecond,
    rawPayloadHex = rawPayloadHex,
    weightKg = weightKg,
    rawWeight = rawWeight,
    impedanceOhm = impedanceOhm,
    bmi = bmi,
    bodyFatPercent = bodyFatPercent,
    bodyFatMassKg = bodyFatMassKg,
    waterPercent = waterPercent,
    waterMassKg = waterMassKg,
    muscleMassKg = muscleMassKg,
    skeletalMuscleMassKg = skeletalMuscleMassKg,
    boneMassKg = boneMassKg,
    proteinPercent = proteinPercent,
    proteinMassKg = proteinMassKg,
    visceralFatLevel = visceralFatLevel,
    basalMetabolicRateKcal = basalMetabolicRateKcal,
    metabolicAge = metabolicAge,
    leanBodyMassKg = leanBodyMassKg,
    algorithmVersion = algorithmVersion,
    healthConnectStatus = healthConnectStatus.name,
    healthConnectError = healthConnectError,
    healthConnectWeightSynced = healthConnectWeightSynced,
    createdAtEpochMillis = createdAtEpochMillis,
    accountId = accountId,
    externalSyncPolicy = externalSyncPolicy.name,
    sourcePendingId = sourcePendingId,
    deduplicationHash = deduplicationHash,
    healthConnectSyncedCalculatedValues = healthConnectSyncedCalculatedValues,
    ratingHeightCm = ratingHeightCm,
    ratingHeightOrigin = ratingHeightOrigin,
    origin = origin,
    comment = normalizeMeasurementComment(comment),
)
