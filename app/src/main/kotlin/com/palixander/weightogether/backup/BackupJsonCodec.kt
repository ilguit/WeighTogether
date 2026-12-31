package com.palixander.weightogether.backup

import com.palixander.weightogether.data.MeasurementType
import com.palixander.weightogether.core.breed.BreedCatalog
import com.palixander.weightogether.core.breed.BreedSpecies
import com.palixander.weightogether.domain.MEASUREMENT_COMMENT_MAX_LENGTH
import com.palixander.weightogether.domain.PetSpecies
import com.palixander.weightogether.domain.isValidMeasurementComment
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import java.time.Instant

class BackupJsonCodec(
    private val gson: Gson = GsonBuilder().disableHtmlEscaping().serializeNulls().create(),
    private val breedCatalog: BreedCatalog = BreedCatalog.bundled(),
) {
    fun encode(document: BackupDocumentV1): String {
        try {
            validate(document)
        } catch (error: BackupException) {
            throw error
        } catch (error: RuntimeException) {
            throw BackupException.Invalid("$", error.message ?: "invalid value")
        }
        val root = gson.toJsonTree(document).asJsonObject
        if (document.schemaVersion < BACKUP_SCHEMA_VERSION_V9) {
            root.getAsJsonArray("pets").forEach { it.asJsonObject.remove("heightCm") }
        }
        if (document.schemaVersion < BACKUP_SCHEMA_VERSION_V10) {
            root.getAsJsonArray("measurements").forEach { it.asJsonObject.remove("comment") }
        }
        if (document.schemaVersion < BACKUP_SCHEMA_VERSION_V11) {
            root.getAsJsonArray("petMeasurements").forEach { it.asJsonObject.remove("comment") }
        }
        if (document.schemaVersion < BACKUP_SCHEMA_VERSION_V5) {
            root.getAsJsonArray("measurements").forEach { it.asJsonObject.remove("origin") }
            root.getAsJsonArray("petMeasurements").forEach { it.asJsonObject.remove("origin") }
        }
        if (document.schemaVersion < BACKUP_SCHEMA_VERSION_V6) {
            root.getAsJsonArray("petMeasurements").forEach { it.asJsonObject.remove("isManuallyEdited") }
        }
        if (document.schemaVersion < BACKUP_SCHEMA_VERSION_V7) root.remove("reminderSchedules")
        if (document.schemaVersion == BACKUP_SCHEMA_VERSION_V7) {
            root.getAsJsonArray("reminderSchedules").forEach { it.asJsonObject.remove("alarmSoundUri") }
        }
        if (document.schemaVersion < BACKUP_SCHEMA_VERSION_V3) {
            root.getAsJsonArray("measurements").forEach { element ->
                (MEASUREMENT_KEYS_V3 - MEASUREMENT_KEYS_V1_V2).forEach(element.asJsonObject::remove)
            }
        }
        if (document.schemaVersion == BACKUP_SCHEMA_VERSION_V1) {
            root.remove("pets")
            root.remove("petMeasurements")
        } else if (document.schemaVersion in BACKUP_SCHEMA_VERSION_V2..BACKUP_SCHEMA_VERSION_V3) {
            root.getAsJsonArray("pets").forEach { element ->
                (PET_KEYS_V3 - PET_KEYS_V2).forEach(element.asJsonObject::remove)
            }
        }
        return gson.toJson(root)
    }

    fun decode(json: String): BackupDocumentV1 {
        val root = try {
            JsonParser.parseString(json).requiredObject("$")
        } catch (error: BackupException) {
            throw error
        } catch (error: JsonParseException) {
            throw BackupException.Corrupt(error)
        } catch (error: IllegalStateException) {
            throw BackupException.Corrupt(error)
        }

        val versionElement = root.get("schemaVersion")
        val version = versionElement?.takeIf {
            it.isJsonPrimitive && it.asJsonPrimitive.isNumber
        }?.let { runCatching { it.asInt }.getOrNull() }
        if (version !in SUPPORTED_VERSIONS) {
            throw BackupException.UnsupportedVersion(version)
        }
        val supportedVersion = requireNotNull(version)

        checkShape(root, supportedVersion)
        if (supportedVersion == BACKUP_SCHEMA_VERSION_V1) {
            root.add("pets", com.google.gson.JsonArray())
            root.add("petMeasurements", com.google.gson.JsonArray())
        }
        if (supportedVersion < BACKUP_SCHEMA_VERSION_V5) {
            root.array("measurements").forEach { it.asJsonObject.addProperty("origin", "LEGACY") }
            root.array("petMeasurements").forEach { it.asJsonObject.addProperty("origin", "LEGACY") }
        }
        if (supportedVersion < BACKUP_SCHEMA_VERSION_V6) {
            root.array("petMeasurements").forEach { it.asJsonObject.addProperty("isManuallyEdited", false) }
        }
        if (supportedVersion < BACKUP_SCHEMA_VERSION_V7) root.add("reminderSchedules", com.google.gson.JsonArray())
        var document = try {
            gson.fromJson(root, BackupDocumentV1::class.java)
        } catch (error: JsonParseException) {
            throw BackupException.Invalid("$", error.message ?: "type mismatch")
        }
        if (supportedVersion < BACKUP_SCHEMA_VERSION_V3) {
            val importedAccountsById = document.accounts.associateBy { it.id }
            document = document.copy(
                measurements = document.measurements.map { measurement ->
                    measurement.copy(
                        ratingHeightCm = importedAccountsById[measurement.accountId]?.profile?.heightCm,
                        ratingHeightOrigin = com.palixander.weightogether.data.RatingHeightOrigin.RESTORED_CURRENT_ACCOUNT,
                    )
                },
            )
        }
        validate(document)
        return document
    }

    private fun checkShape(root: JsonObject, version: Int) {
        root.requireKeys("$", when {
            version == BACKUP_SCHEMA_VERSION_V1 -> ROOT_KEYS_V1
            version < BACKUP_SCHEMA_VERSION_V7 -> ROOT_KEYS_V2
            else -> ROOT_KEYS_V7
        })
        root.requireStrings("$", setOf("format", "exportedAt"))
        root.requireNumbers("$", setOf("schemaVersion"))
        root.array("accounts").forEachIndexed { index, element ->
            val account = element.requiredObject("$.accounts[$index]")
            account.requireKeys("$.accounts[$index]", ACCOUNT_KEYS)
            account.requireStrings("$.accounts[$index]", setOf("id", "displayName", "normalizedName"))
            account.requireNumbers("$.accounts[$index]", setOf("createdAtEpochMillis", "updatedAtEpochMillis"))
            account.objectValue("profile").apply {
                requireKeys("$.accounts[$index].profile", PROFILE_KEYS)
                requireNullableNumbers("$.accounts[$index].profile", setOf("heightCm", "birthDateEpochDay"))
                requireNullableStrings("$.accounts[$index].profile", setOf("sex"))
                requireBooleans("$.accounts[$index].profile", setOf("complete"))
            }
        }
        root.objectValue("appState").apply {
            requireKeys("$.appState", APP_STATE_KEYS)
            requireNullableStrings("$.appState", setOf("primaryAccountId"))
            requireNumbers("$.appState", setOf("weightDeltaKg"))
            requireBooleans("$.appState", setOf("ignoreUnknownMeasurements"))
        }
        root.array("measurements").forEachIndexed { index, element ->
            element.requiredObject("$.measurements[$index]").apply {
                val path = "$.measurements[$index]"
                val expectedKeys = when {
                    version >= BACKUP_SCHEMA_VERSION_V6 -> MEASUREMENT_KEYS_CURRENT + "origin"
                    version >= BACKUP_SCHEMA_VERSION_V5 -> MEASUREMENT_KEYS_CURRENT + setOf("ratingHeightCm", "ratingHeightOrigin", "origin")
                    version >= BACKUP_SCHEMA_VERSION_V3 -> MEASUREMENT_KEYS_CURRENT + setOf("ratingHeightCm", "ratingHeightOrigin")
                    else -> MEASUREMENT_KEYS_CURRENT - setOf("ratingHeightCm", "ratingHeightOrigin")
                }.let { keys -> if (version >= BACKUP_SCHEMA_VERSION_V10) keys + "comment" else keys }
                requireKeys(path, expectedKeys)
                requireStrings(path, MEASUREMENT_STRING_KEYS_CURRENT)
                requireNullableStrings(path, MEASUREMENT_NULLABLE_STRING_KEYS_CURRENT)
                if (version >= BACKUP_SCHEMA_VERSION_V10) requireNullableStrings(path, setOf("comment"))
                if (version >= BACKUP_SCHEMA_VERSION_V5) requireEnum(path, "origin", setOf("LEGACY", "SCALE", "MANUAL"))
                if (version >= BACKUP_SCHEMA_VERSION_V3) requireStrings(path, setOf("ratingHeightOrigin"))
                requireNumbers(path, MEASUREMENT_NUMBER_KEYS)
                requireNullableNumbers(
                    path,
                    if (version >= BACKUP_SCHEMA_VERSION_V3) {
                        MEASUREMENT_NULLABLE_NUMBER_KEYS + "ratingHeightCm"
                    } else {
                        MEASUREMENT_NULLABLE_NUMBER_KEYS
                    },
                )
                requireBooleans(path, MEASUREMENT_BOOLEAN_KEYS_CURRENT)
            }
        }
        root.objectValue("settings").apply {
            requireKeys("$.settings", SETTINGS_KEYS)
            requireNullableStrings("$.settings", setOf("scaleAddress", "scaleName"))
            requireBooleans("$.settings", setOf("reliabilityMode"))
            requireNullableStringArrays("$.settings", setOf("selectedChartMetricKeys", "homeKgChartSeriesKeys"))
        }
        if (version >= BACKUP_SCHEMA_VERSION_V2) {
            root.array("pets").forEachIndexed { index, element ->
                val path = "$.pets[$index]"
                element.requiredObject(path).apply {
                    requireKeys(path, when {
                        version >= BACKUP_SCHEMA_VERSION_V9 -> PET_KEYS_V3 + "heightCm"
                        version >= BACKUP_SCHEMA_VERSION_V4 -> PET_KEYS_V3
                        else -> PET_KEYS_V2
                    })
                    if (version >= BACKUP_SCHEMA_VERSION_V9) requireNullableNumbers(path, setOf("heightCm"))
                    requireStrings(path, setOf("id", "displayName", "normalizedName", "species"))
                    requireEnum(path, "species", setOf("CAT", "DOG", "UNSPECIFIED"))
                    requireNumbers(path, setOf("createdAtEpochMillis", "updatedAtEpochMillis"))
                    if (version >= BACKUP_SCHEMA_VERSION_V4) {
                        requireNullableStrings(path, setOf("sex", "breedId", "dogAdultWeightCategory"))
                        requireNullableNumbers(path, setOf("birthYear", "birthMonth", "birthDay"))
                        requireNullableEnum(path, "sex", setOf("MALE", "FEMALE"))
                        requireNullableEnum(path, "dogAdultWeightCategory", enumValues<com.palixander.weightogether.domain.reference.DogAdultWeightCategory>().map { it.name }.toSet())
                    }
                }
            }
            root.array("petMeasurements").forEachIndexed { index, element ->
                val path = "$.petMeasurements[$index]"
                element.requiredObject(path).apply {
                    requireKeys(path, when {
                        version >= BACKUP_SCHEMA_VERSION_V11 -> PET_MEASUREMENT_KEYS + setOf("origin", "isManuallyEdited", "comment")
                        version >= BACKUP_SCHEMA_VERSION_V6 -> PET_MEASUREMENT_KEYS + setOf("origin", "isManuallyEdited")
                        version >= BACKUP_SCHEMA_VERSION_V5 -> PET_MEASUREMENT_KEYS + "origin"
                        else -> PET_MEASUREMENT_KEYS
                    })
                    requireStrings(path, setOf("id", "petId"))
                    requireNumbers(path, setOf("measuredAtEpochSecond", "petWeightKg"))
                    if (version >= BACKUP_SCHEMA_VERSION_V5) {
                        requireNullableNumbers(path, setOf("firstWeightKg", "secondWeightKg"))
                        requireEnum(path, "origin", setOf("LEGACY", "SCALE", "MANUAL"))
                    } else {
                        requireNumbers(path, setOf("firstWeightKg", "secondWeightKg"))
                    }
                    if (version >= BACKUP_SCHEMA_VERSION_V6) requireBooleans(path, setOf("isManuallyEdited"))
                    if (version >= BACKUP_SCHEMA_VERSION_V11) requireNullableStrings(path, setOf("comment"))
                }
            }
        }
        if (version >= BACKUP_SCHEMA_VERSION_V7) {
            root.array("reminderSchedules").forEachIndexed { index, element ->
                val path = "$.reminderSchedules[$index]"
                element.requiredObject(path).apply {
                    requireKeys(path, if (version >= BACKUP_SCHEMA_VERSION_V8) REMINDER_SCHEDULE_KEYS else REMINDER_SCHEDULE_KEYS - "alarmSoundUri")
                    requireStrings(path, setOf("id", "ownerType", "ownerId", "importance"))
                    requireEnum(path, "ownerType", setOf("ACCOUNT", "PET"))
                    requireEnum(path, "importance", setOf("REGULAR", "ALARM"))
                    requireNumbers(path, setOf("minuteOfDay", "weekdaysMask", "createdAtEpochMillis", "updatedAtEpochMillis"))
                    requireBooleans(path, setOf("enabled"))
                    if (version >= BACKUP_SCHEMA_VERSION_V8) requireNullableStrings(path, setOf("alarmSoundUri"))
                }
            }
        }
    }

    private fun validate(document: BackupDocumentV1) {
        invalidUnless(document.format == BACKUP_FORMAT_ID, "$.format", "unexpected format")
        if (document.schemaVersion !in SUPPORTED_VERSIONS) {
            throw BackupException.UnsupportedVersion(document.schemaVersion)
        }
        invalidUnless(runCatching { Instant.parse(document.exportedAt) }.isSuccess, "$.exportedAt", "expected ISO-8601 instant")
        if (document.accounts.size > MAX_BACKUP_ACCOUNTS) {
            throw BackupException.Limits("$.accounts", MAX_BACKUP_ACCOUNTS)
        }
        if (document.measurements.size > MAX_BACKUP_MEASUREMENTS) {
            throw BackupException.Limits("$.measurements", MAX_BACKUP_MEASUREMENTS)
        }
        if (document.pets.size > MAX_BACKUP_PETS) {
            throw BackupException.Limits("$.pets", MAX_BACKUP_PETS)
        }
        if (document.petMeasurements.size > MAX_BACKUP_PET_MEASUREMENTS) {
            throw BackupException.Limits("$.petMeasurements", MAX_BACKUP_PET_MEASUREMENTS)
        }
        if (document.reminderSchedules.size > MAX_BACKUP_REMINDER_SCHEDULES) {
            throw BackupException.Limits("$.reminderSchedules", MAX_BACKUP_REMINDER_SCHEDULES)
        }

        unique(document.accounts.map { it.id }, "account id")
        document.accounts.forEachIndexed { index, account ->
            val path = "$.accounts[$index]"
            invalidUnless(account.id.isNotBlank(), "$path.id", "must not be blank")
            invalidUnless(account.displayName.isNotBlank(), "$path.displayName", "must not be blank")
            invalidUnless(account.normalizedName.isNotBlank(), "$path.normalizedName", "must not be blank")
            invalidUnless(account.updatedAtEpochMillis >= account.createdAtEpochMillis, "$path.updatedAtEpochMillis", "precedes creation")
            account.profile.heightCm?.let {
                invalidUnless(it.isFinite() && it > 0.0, "$path.profile.heightCm", "must be positive and finite")
            }
            if (account.profile.complete) {
                invalidUnless(account.profile.heightCm != null && account.profile.birthDateEpochDay != null && account.profile.sex != null, "$path.profile", "complete profile has missing fields")
            }
        }

        finiteInRange(document.appState.weightDeltaKg, 0.1, 50.0, "$.appState.weightDeltaKg")
        val accountIds = document.accounts.mapTo(hashSetOf()) { it.id }
        document.appState.primaryAccountId?.let {
            if (it !in accountIds) throw BackupException.MissingAccount(it)
        }
        validateKeys(document.settings.selectedChartMetricKeys, "$.settings.selectedChartMetricKeys")
        validateKeys(document.settings.homeKgChartSeriesKeys, "$.settings.homeKgChartSeriesKeys")

        unique(document.measurements.map { it.id }, "measurement id")
        unique(document.measurements.map { it.fingerprint }, "measurement fingerprint")
        unique(document.measurements.mapNotNull { it.sourcePendingId }, "measurement source pending id")
        unique(document.measurements.mapNotNull { it.deduplicationHash }, "measurement deduplication hash")
        document.measurements.forEachIndexed { index, measurement ->
            val path = "$.measurements[$index]"
            invalidUnless(measurement.origin != null, "$path.origin", "unknown origin")
            if (document.schemaVersion < BACKUP_SCHEMA_VERSION_V5) {
                invalidUnless(measurement.origin == com.palixander.weightogether.domain.MeasurementOrigin.LEGACY, "$path.origin", "requires v5")
            }
            if (measurement.origin == com.palixander.weightogether.domain.MeasurementOrigin.MANUAL) {
                invalidUnless(measurement.measurementType == MeasurementType.WEIGHT_ONLY, "$path.measurementType", "manual input is weight only")
            }
            if (measurement.accountId !in accountIds) throw BackupException.MissingAccount(measurement.accountId)
            invalidUnless(measurement.id.isNotBlank(), "$path.id", "must not be blank")
            invalidUnless(measurement.fingerprint.isNotBlank(), "$path.fingerprint", "must not be blank")
            invalidUnless(measurement.deviceAddress.isNotBlank(), "$path.deviceAddress", "must not be blank")
            invalidUnless(measurement.rawPayloadHex.length % 2 == 0 && measurement.rawPayloadHex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }, "$path.rawPayloadHex", "must be hexadecimal")
            invalidUnless(measurement.weightKg.isFinite() && measurement.weightKg > 0.0, "$path.weightKg", "must be positive and finite")
            invalidUnless(measurement.measurementType != null, "$path.measurementType", "unknown enum value")
            invalidUnless(measurement.healthConnectStatus != null, "$path.healthConnectStatus", "unknown enum value")
            invalidUnless(measurement.externalSyncPolicy != null, "$path.externalSyncPolicy", "unknown enum value")
            val calculated = listOf(
                measurement.bmi,
                measurement.bodyFatPercent,
                measurement.bodyFatMassKg,
                measurement.waterPercent,
                measurement.waterMassKg,
                measurement.muscleMassKg,
                measurement.skeletalMuscleMassKg,
                measurement.boneMassKg,
                measurement.proteinPercent,
                measurement.proteinMassKg,
                measurement.visceralFatLevel,
                measurement.basalMetabolicRateKcal,
                measurement.leanBodyMassKg,
            )
            invalidUnless(calculated.all { it == null || it.isFinite() }, path, "calculated values must be finite")
            if (document.schemaVersion >= BACKUP_SCHEMA_VERSION_V3) {
                measurement.ratingHeightCm?.let {
                    invalidUnless(it.isFinite() && it > 0.0, "$path.ratingHeightCm", "must be positive and finite")
                }
                invalidUnless(
                    measurement.ratingHeightOrigin != null,
                    "$path.ratingHeightOrigin",
                    "must be a known origin",
                )
            }
            if (document.schemaVersion < BACKUP_SCHEMA_VERSION_V10) {
                invalidUnless(measurement.comment == null, "$path.comment", "requires schema v10")
            }
            measurement.comment?.let {
                invalidUnless(isValidMeasurementComment(it), "$path.comment", "must be at most $MEASUREMENT_COMMENT_MAX_LENGTH characters")
            }
            if (measurement.measurementType == MeasurementType.FULL) {
                invalidUnless(measurement.impedanceOhm != null && measurement.algorithmVersion != null && calculated.all { it != null } && measurement.metabolicAge != null, path, "full measurement has missing calculated fields")
            }
        }
        if (document.schemaVersion == BACKUP_SCHEMA_VERSION_V1 &&
            (document.pets.isNotEmpty() || document.petMeasurements.isNotEmpty())
        ) {
            throw BackupException.Invalid("$", "schema v1 cannot contain pet data")
        }
        if (document.schemaVersion in BACKUP_SCHEMA_VERSION_V2..BACKUP_SCHEMA_VERSION_V3) {
            document.pets.forEachIndexed { index, pet ->
                val path = "$.pets[$index]"
                invalidUnless(pet.sex == null, "$path.sex", "requires schema v4")
                invalidUnless(pet.breedId == null, "$path.breedId", "requires schema v4")
                invalidUnless(pet.birthYear == null, "$path.birthYear", "requires schema v4")
                invalidUnless(pet.birthMonth == null, "$path.birthMonth", "requires schema v4")
                invalidUnless(pet.birthDay == null, "$path.birthDay", "requires schema v4")
                invalidUnless(pet.dogAdultWeightCategory == null, "$path.dogAdultWeightCategory", "requires schema v4")
            }
        }
        unique(document.pets.map { it.id }, "pet id")
        unique(document.pets.map { it.normalizedName }, "pet normalized name")
        document.pets.forEachIndexed { index, pet ->
            val path = "$.pets[$index]"
            invalidUnless(pet.id.isNotBlank(), "$path.id", "must not be blank")
            invalidUnless(pet.displayName.isNotBlank(), "$path.displayName", "must not be blank")
            invalidUnless(pet.normalizedName.isNotBlank(), "$path.normalizedName", "must not be blank")
            invalidUnless(pet.species != null, "$path.species", "unknown enum value")
            invalidUnless(pet.updatedAtEpochMillis >= pet.createdAtEpochMillis, "$path.updatedAtEpochMillis", "precedes creation")
            pet.breedId?.let { breedId ->
                invalidUnless(breedId.isNotBlank() && breedId == breedId.trim(), "$path.breedId", "must be non-blank and trimmed")
                breedCatalog.findById(breedId)?.let { breed ->
                    val expectedSpecies = if (breed.species == BreedSpecies.CAT) PetSpecies.CAT else PetSpecies.DOG
                    invalidUnless(pet.species == expectedSpecies, "$path.breedId", "breed species does not match pet species")
                }
            }
            invalidUnless(pet.species == PetSpecies.DOG || pet.dogAdultWeightCategory == null,
                "$path.dogAdultWeightCategory", "requires DOG species")
            invalidUnless(document.schemaVersion >= BACKUP_SCHEMA_VERSION_V9 || pet.heightCm == null,
                "$path.heightCm", "requires schema v9")
            invalidUnless(pet.heightCm == null || (pet.heightCm.isFinite() && pet.heightCm > 0.0),
                "$path.heightCm", "must be finite and positive")
            validateBirthDate(pet, path)
        }
        val petIds = document.pets.mapTo(hashSetOf()) { it.id }
        unique(document.petMeasurements.map { it.id }, "pet measurement id")
        document.petMeasurements.forEachIndexed { index, measurement ->
            val path = "$.petMeasurements[$index]"
            if (document.schemaVersion < BACKUP_SCHEMA_VERSION_V5) {
                invalidUnless(measurement.origin == com.palixander.weightogether.domain.MeasurementOrigin.LEGACY, "$path.origin", "requires v5")
            }
            if (document.schemaVersion < BACKUP_SCHEMA_VERSION_V6) {
                invalidUnless(!measurement.isManuallyEdited, "$path.isManuallyEdited", "requires v6")
            }
            if (document.schemaVersion < BACKUP_SCHEMA_VERSION_V11) {
                invalidUnless(measurement.comment == null, "$path.comment", "requires schema v11")
            }
            measurement.comment?.let {
                invalidUnless(isValidMeasurementComment(it), "$path.comment", "must be at most $MEASUREMENT_COMMENT_MAX_LENGTH characters")
            }
            if (measurement.petId !in petIds) throw BackupException.MissingPet(measurement.petId)
            invalidUnless(measurement.id.isNotBlank(), "$path.id", "must not be blank")
            invalidUnless(measurement.petId.isNotBlank(), "$path.petId", "must not be blank")
            val valid = runCatching {
                com.palixander.weightogether.domain.PetMeasurement(
                    measurement.id, com.palixander.weightogether.domain.PetId(measurement.petId),
                    java.time.Instant.ofEpochSecond(measurement.measuredAtEpochSecond),
                    measurement.firstWeightKg, measurement.secondWeightKg, measurement.petWeightKg,
                    measurement.origin, measurement.isManuallyEdited, measurement.comment,
                )
            }.isSuccess
            invalidUnless(valid, path, "invalid pet weight or source readings")
        }
        if (document.schemaVersion < BACKUP_SCHEMA_VERSION_V7 && document.reminderSchedules.isNotEmpty()) {
            throw BackupException.Invalid("$.reminderSchedules", "requires schema v7")
        }
        unique(document.reminderSchedules.map { it.id }, "reminder schedule id")
        val semantics = mutableSetOf<String>()
        document.reminderSchedules.forEachIndexed { index, schedule ->
            val path = "$.reminderSchedules[$index]"
            invalidUnless(schedule.id.isNotBlank(), "$path.id", "must not be blank")
            invalidUnless(schedule.ownerId.isNotBlank(), "$path.ownerId", "must not be blank")
            invalidUnless(schedule.minuteOfDay in 0..1439, "$path.minuteOfDay", "must be 0..1439")
            invalidUnless(schedule.weekdaysMask in 1..127, "$path.weekdaysMask", "must select weekdays only")
            invalidUnless(schedule.updatedAtEpochMillis >= schedule.createdAtEpochMillis, "$path.updatedAtEpochMillis", "precedes creation")
            when (schedule.ownerType) {
                com.palixander.weightogether.data.WeighingReminderOwnerType.ACCOUNT ->
                    if (schedule.ownerId !in accountIds) throw BackupException.MissingReminderOwner(schedule.ownerType, schedule.ownerId)
                com.palixander.weightogether.data.WeighingReminderOwnerType.PET ->
                    if (schedule.ownerId !in petIds) throw BackupException.MissingReminderOwner(schedule.ownerType, schedule.ownerId)
            }
            val semantic = "${schedule.ownerType}:${schedule.ownerId}:${schedule.minuteOfDay}:${schedule.weekdaysMask}:${schedule.importance}"
            if (!semantics.add(semantic)) throw BackupException.Duplicate("reminder schedule semantics", semantic)
        }
    }

    private fun validateBirthDate(pet: BackupPetV2, path: String) {
        val year = pet.birthYear
        val month = pet.birthMonth
        val day = pet.birthDay
        invalidUnless(year != null || month == null, "$path.birthMonth", "requires birthYear")
        invalidUnless(month != null || day == null, "$path.birthDay", "requires birthMonth")
        if (year != null) {
            val valid = runCatching {
                when {
                    month == null -> java.time.Year.of(year)
                    day == null -> java.time.YearMonth.of(year, month)
                    else -> java.time.LocalDate.of(year, month, day)
                }
            }.isSuccess
            invalidUnless(valid, "$path.birthYear", "invalid partial birth date")
        }
    }

    private fun validateKeys(keys: List<String>?, path: String) {
        if (keys == null) return
        if (keys.size > MAX_BACKUP_SERIES_KEYS) throw BackupException.Limits(path, MAX_BACKUP_SERIES_KEYS)
        invalidUnless(keys.all(String::isNotBlank), path, "contains a blank key")
        if (keys.size != keys.toSet().size) throw BackupException.Duplicate(path, "key")
    }

    private fun finiteInRange(value: Double, minimum: Double, maximum: Double, path: String) {
        invalidUnless(value.isFinite() && value in minimum..maximum, path, "must be between $minimum and $maximum")
    }

    private fun unique(values: List<String>, path: String) {
        val duplicate = values.groupingBy { it }.eachCount().entries.firstOrNull { it.value > 1 }?.key
        if (duplicate != null) throw BackupException.Duplicate(path, duplicate)
    }

    private fun invalidUnless(condition: Boolean, path: String, detail: String) {
        if (!condition) throw BackupException.Invalid(path, detail)
    }

    private fun JsonObject.requireKeys(path: String, expected: Set<String>) {
        requireKeys(path, expected, emptySet())
    }

    private fun JsonObject.requireKeys(path: String, expected: Set<String>, optional: Set<String>) {
        val missing = expected - keySet()
        if (missing.isNotEmpty()) throw BackupException.Invalid(path, "missing ${missing.first()}")
        val unknown = keySet() - expected - optional
        if (unknown.isNotEmpty()) throw BackupException.Invalid(path, "unknown ${unknown.first()}")
    }

    private fun JsonObject.requireStrings(path: String, names: Set<String>) = names.forEach { name ->
        val value = get(name)
        if (value == null || !value.isJsonPrimitive || !value.asJsonPrimitive.isString) throw BackupException.Invalid("$path.$name", "expected string")
    }

    private fun JsonObject.requireNullableStrings(path: String, names: Set<String>) = names.forEach { name ->
        if (!get(name).isJsonNull) requireStrings(path, setOf(name))
    }

    private fun JsonObject.requireNumbers(path: String, names: Set<String>) = names.forEach { name ->
        val value = get(name)
        if (value == null || !value.isJsonPrimitive || !value.asJsonPrimitive.isNumber) throw BackupException.Invalid("$path.$name", "expected number")
    }

    private fun JsonObject.requireNullableNumbers(path: String, names: Set<String>) = names.forEach { name ->
        if (!get(name).isJsonNull) requireNumbers(path, setOf(name))
    }

    private fun JsonObject.requireBooleans(path: String, names: Set<String>) = names.forEach { name ->
        val value = get(name)
        if (value == null || !value.isJsonPrimitive || !value.asJsonPrimitive.isBoolean) throw BackupException.Invalid("$path.$name", "expected boolean")
    }

    private fun JsonObject.requireNullableStringArrays(path: String, names: Set<String>) = names.forEach { name ->
        val value = get(name)
        if (value.isJsonNull) return@forEach
        if (!value.isJsonArray || value.asJsonArray.any { !it.isJsonPrimitive || !it.asJsonPrimitive.isString }) {
            throw BackupException.Invalid("$path.$name", "expected string array")
        }
    }

    private fun JsonObject.requireEnum(path: String, name: String, values: Set<String>) {
        requireStrings(path, setOf(name))
        if (get(name).asString !in values) throw BackupException.Invalid("$path.$name", "unknown enum value")
    }

    private fun JsonObject.requireNullableEnum(path: String, name: String, values: Set<String>) {
        if (!get(name).isJsonNull) requireEnum(path, name, values)
    }

    private fun JsonObject.objectValue(name: String): JsonObject =
        get(name)?.requiredObject("$.$name") ?: throw BackupException.Invalid("$.$name", "missing")

    private fun JsonObject.array(name: String) = try {
        get(name)?.asJsonArray ?: throw BackupException.Invalid("$.$name", "missing")
    } catch (error: IllegalStateException) {
        throw BackupException.Invalid("$.$name", "expected array")
    }

    private fun JsonElement.requiredObject(path: String): JsonObject = try {
        asJsonObject
    } catch (error: IllegalStateException) {
        throw BackupException.Invalid(path, "expected object")
    }

    private companion object {
        val ROOT_KEYS_V1 = setOf("format", "schemaVersion", "exportedAt", "accounts", "appState", "measurements", "settings")
        val ROOT_KEYS_V2 = ROOT_KEYS_V1 + setOf("pets", "petMeasurements")
        val ROOT_KEYS_V7 = ROOT_KEYS_V2 + "reminderSchedules"
        val REMINDER_SCHEDULE_KEYS = setOf(
            "id", "ownerType", "ownerId", "minuteOfDay", "weekdaysMask", "importance", "enabled",
            "createdAtEpochMillis", "updatedAtEpochMillis", "alarmSoundUri",
        )
        val PET_KEYS_V2 = setOf("id", "displayName", "normalizedName", "species", "createdAtEpochMillis", "updatedAtEpochMillis")
        val PET_KEYS_V3 = PET_KEYS_V2 + setOf("sex", "breedId", "birthYear", "birthMonth", "birthDay", "dogAdultWeightCategory")
        val PET_MEASUREMENT_KEYS = setOf("id", "petId", "measuredAtEpochSecond", "firstWeightKg", "secondWeightKg", "petWeightKg")
        val ACCOUNT_KEYS = setOf("id", "displayName", "normalizedName", "profile", "createdAtEpochMillis", "updatedAtEpochMillis")
        val PROFILE_KEYS = setOf("heightCm", "birthDateEpochDay", "sex", "complete")
        val APP_STATE_KEYS = setOf("primaryAccountId", "weightDeltaKg", "ignoreUnknownMeasurements")
        val SETTINGS_KEYS = setOf("scaleAddress", "scaleName", "reliabilityMode", "selectedChartMetricKeys", "homeKgChartSeriesKeys")
        val MEASUREMENT_KEYS_V1_V2 = setOf(
            "id", "fingerprint", "measurementType", "deviceAddress", "measuredAtEpochSecond", "rawPayloadHex", "weightKg", "rawWeight",
            "impedanceOhm", "bmi", "bodyFatPercent", "bodyFatMassKg", "waterPercent", "waterMassKg", "muscleMassKg", "skeletalMuscleMassKg",
            "boneMassKg", "proteinPercent", "proteinMassKg", "visceralFatLevel", "basalMetabolicRateKcal", "metabolicAge", "leanBodyMassKg",
            "algorithmVersion", "healthConnectStatus", "healthConnectError",
            "healthConnectWeightSynced", "createdAtEpochMillis", "accountId", "externalSyncPolicy", "sourcePendingId", "deduplicationHash",
            "healthConnectSyncedCalculatedValues",
        )
        val MEASUREMENT_KEYS_V3 = MEASUREMENT_KEYS_V1_V2 + setOf("ratingHeightCm", "ratingHeightOrigin")
        val MEASUREMENT_KEYS_CURRENT = MEASUREMENT_KEYS_V3
        val MEASUREMENT_STRING_KEYS_CURRENT = setOf("id", "fingerprint", "measurementType", "deviceAddress", "rawPayloadHex", "healthConnectStatus", "accountId", "externalSyncPolicy")
        val MEASUREMENT_NULLABLE_STRING_KEYS_CURRENT = setOf("algorithmVersion", "healthConnectError", "sourcePendingId", "deduplicationHash", "healthConnectSyncedCalculatedValues")
        val MEASUREMENT_NUMBER_KEYS = setOf("measuredAtEpochSecond", "weightKg", "rawWeight", "createdAtEpochMillis")
        val MEASUREMENT_NULLABLE_NUMBER_KEYS = setOf("impedanceOhm", "bmi", "bodyFatPercent", "bodyFatMassKg", "waterPercent", "waterMassKg", "muscleMassKg", "skeletalMuscleMassKg", "boneMassKg", "proteinPercent", "proteinMassKg", "visceralFatLevel", "basalMetabolicRateKcal", "metabolicAge", "leanBodyMassKg")
        val MEASUREMENT_BOOLEAN_KEYS_CURRENT = setOf("healthConnectWeightSynced")
        val SUPPORTED_VERSIONS = setOf(
            BACKUP_SCHEMA_VERSION_V1,
            BACKUP_SCHEMA_VERSION_V2,
            BACKUP_SCHEMA_VERSION_V3,
            BACKUP_SCHEMA_VERSION_V4,
            BACKUP_SCHEMA_VERSION_V5,
            BACKUP_SCHEMA_VERSION_V6,
            BACKUP_SCHEMA_VERSION_V7,
            BACKUP_SCHEMA_VERSION_V8,
            BACKUP_SCHEMA_VERSION_V9,
            BACKUP_SCHEMA_VERSION_V10,
            BACKUP_SCHEMA_VERSION_V11,
        )
    }
}
