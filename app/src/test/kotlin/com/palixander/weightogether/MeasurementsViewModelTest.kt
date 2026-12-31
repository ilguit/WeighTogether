package com.palixander.weightogether

import com.palixander.weightogether.data.ExternalSyncDestination
import com.palixander.weightogether.core.BodyComposition
import com.palixander.weightogether.core.BodyCompositionCalculator
import com.palixander.weightogether.core.Sex
import com.palixander.weightogether.core.UserProfile
import com.palixander.weightogether.data.FakeMeasurementDao
import com.palixander.weightogether.data.FakeSyncScheduler
import com.palixander.weightogether.data.MeasurementEntity
import com.palixander.weightogether.data.MeasurementMutationResult
import com.palixander.weightogether.data.MeasurementRepository
import com.palixander.weightogether.data.MeasurementType
import com.palixander.weightogether.data.SyncStatus
import com.palixander.weightogether.domain.ExternalSyncPolicy
import com.palixander.weightogether.domain.Account
import com.palixander.weightogether.domain.AccountId
import com.palixander.weightogether.domain.AccountProfile
import com.palixander.weightogether.domain.PendingMeasurement
import com.palixander.weightogether.domain.PendingMeasurementId
import com.palixander.weightogether.measurements.MeasurementDeleteConfirmation
import com.palixander.weightogether.measurements.MeasurementEditorDraft
import com.palixander.weightogether.measurements.MeasurementEditorOrigin
import com.palixander.weightogether.measurements.MeasurementEditorState
import com.palixander.weightogether.measurements.MeasurementSummaryPresentation
import com.palixander.weightogether.measurements.MeasurementUiType
import com.palixander.weightogether.measurements.MeasurementUiValues
import com.palixander.weightogether.measurements.MeasurementsDestination
import com.palixander.weightogether.measurements.MeasurementsNavigationState
import com.palixander.weightogether.measurements.MeasurementsUiState
import com.palixander.weightogether.measurements.PendingClearConfirmation
import com.palixander.weightogether.measurements.buildHomeKgChartUiState
import com.palixander.weightogether.measurements.toPreliminaryMeasurementUiItem
import com.palixander.weightogether.ui.accounts.AccountSelectorUiState
import com.palixander.weightogether.ui.text.uiText
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking

class MeasurementsViewModelTest {
    @Test
    fun pendingClearFailureKeepsRetryableDialogAndEmitsSnackbar() {
        val interaction = MutableStateFlow(
            MeasurementsInteractionState(
                pendingClearConfirmation = PendingClearConfirmation(
                    count = 3,
                    isClearing = true,
                ),
            ),
        )
        val messages = mutableListOf<com.palixander.weightogether.ui.text.UiText>()

        handlePendingClearFailure(interaction, messages::add)

        assertEquals(
            PendingClearConfirmation(
                count = 3,
                errorMessage = com.palixander.weightogether.ui.text.uiText(R.string.error_clear_measurements),
            ),
            interaction.value.pendingClearConfirmation,
        )
        assertEquals(
            listOf(com.palixander.weightogether.ui.text.uiText(R.string.error_clear_measurements)),
            messages,
        )
    }

    @Test
    fun manualOriginSurvivesEditedLocalOnlyPresentation() {
        for (origin in com.palixander.weightogether.domain.MeasurementOrigin.entries) {
            val item = measurement("origin").copy(
                origin = origin,
                measurementType = com.palixander.weightogether.data.MeasurementType.WEIGHT_ONLY,
                weightKg = 4.125,
                externalSyncPolicy = "USER_LOCAL",
            ).toMeasurementUiItem(false)
            assertEquals(origin, item.origin)
            assertTrue(item.isManuallyEdited)
            assertTrue(item.isWeightOnly)
            assertEquals(4.125, item.values.weightKg, 0.0)
        }
    }

    @Test
    fun delayedOldHeavyPresentationCannotAppearUnderNewAccountSelector() = runBlocking {
        val accountA = account("account-a")
        val accountB = account("account-b")
        val selectionA = measurementSelection(accountA, epoch = 0L)
        val selectionB = measurementSelection(accountB, epoch = 1L)
        val itemA = buildMeasurementPresentationItems(
            AccountMeasurementPresentationSource(finalized = listOf(measurement("measurement-a"))),
            Instant.EPOCH,
        ) { _, _ -> null }.single()
        val itemB = buildMeasurementPresentationItems(
            AccountMeasurementPresentationSource(finalized = listOf(measurement("measurement-b"))),
            Instant.EPOCH,
        ) { _, _ -> null }.single()
        val presentationA = measurementPresentation(selectionA, itemA)
        val presentationB = measurementPresentation(selectionB, itemB)
        val firstCombined = CompletableDeferred<Unit>()
        val selectionBPublished = CompletableDeferred<Unit>()

        val heavy = flow {
            emit(presentationA)
            selectionBPublished.await()
            emit(presentationA) // Non-cooperative old calculation finishes late.
            emit(presentationB)
        }
        val lightweight = flow {
            emit(measurementLoad(selectionA, accountA))
            firstCombined.await()
            emit(measurementLoad(selectionB, accountB))
            selectionBPublished.complete(Unit)
        }
        val states = mutableListOf<MeasurementsPresentation>()

        mergeMeasurementPresentationUpdates(
            presentations = heavy,
            measurements = lightweight,
            now = { Instant.EPOCH },
            preliminaryComposition = { _, _ -> null },
        ).take(4).collect { state ->
            states += state
            if (states.size == 1) firstCombined.complete(Unit)
        }

        assertEquals(listOf("measurement-a"), states.first().items.map { it.id })
        assertTrue(states.drop(1).filter { it.accountSelection == selectionB }.all { state ->
            state.items.none { it.id == "measurement-a" }
        })
        assertTrue(states[1].loadState is AccountScopedLoad.Loading)
        assertTrue(states[1].items.isEmpty())
        assertEquals(null, states[1].summary)
        assertTrue(states[1].homeKgChart.series.all { it.points.isEmpty() })
        assertEquals(listOf("measurement-b"), states.last().items.map { it.id })
    }

    @Test
    fun newAccountSnapshotPreservesHistoryAndAtomicallyClearsOldEditorAndDelete() {
        val oldAccount = AccountId("account-a")
        val editor = MeasurementEditorState(
            measurementId = "old-measurement",
            measuredAtEpochSecond = 1L,
            draft = MeasurementEditorDraft.fromWeight(70.0),
            type = MeasurementUiType.WEIGHT_ONLY,
        )
        val stale = MeasurementsInteractionState(
            selection = AccountSelection(oldAccount),
            navigation = MeasurementsNavigationState()
                .showHistory()
                .showEditor(MeasurementEditorOrigin.HISTORY),
            editor = editor,
            deleteConfirmation = MeasurementDeleteConfirmation(
                measurementId = "old-measurement",
                measuredAtEpochSecond = 1L,
                weightKg = 70.0,
            ),
        )

        val normalized = stale.normalizedFor(AccountSelection(AccountId("account-b"), 1L))

        assertEquals(AccountId("account-b"), normalized.accountId)
        assertEquals(MeasurementsDestination.HISTORY, normalized.navigation.destination)
        assertEquals(null, normalized.editor)
        assertEquals(null, normalized.deleteConfirmation)
    }

    @Test
    fun unchangedSelectionPreservesInteractionInstance() {
        val current = populatedInteraction()

        assertSame(current, current.normalizedFor(current.selection.copy()))
    }

    @Test
    fun newGenerationOfSameAccountClearsAllTransientStateAndTokens() {
        val current = populatedInteraction()
        val nextSelection = AccountSelection(current.accountId, 1L)

        val normalized = current.normalizedFor(nextSelection)

        assertEquals(
            MeasurementsInteractionState(
                selection = nextSelection,
                navigation = MeasurementsNavigationState(
                    destination = MeasurementsDestination.HISTORY,
                    editorOrigin = MeasurementEditorOrigin.HISTORY,
                ),
            ),
            normalized,
        )
    }

    @Test
    fun currentSaveOperationAcceptsCompletion() {
        val current = populatedInteraction()
        val state = MutableStateFlow(current)

        val accepted = state.acceptOperation(current.saveOperation!!, current.selection) {
            it.afterSaveCompletion(MeasurementMutationResult.Success)
        }

        assertTrue(accepted)
        assertEquals(
            current.copy(navigation = current.navigation.back(), editor = null, saveOperation = null),
            state.value,
        )
    }

    @Test
    fun currentDeleteRequestAcceptsConfirmationAndClearsRequestToken() {
        val current = populatedInteraction()
        val state = MutableStateFlow(current)
        val requested = confirmation(current.deleteRequestOperation!!.measurementId)

        val accepted = state.acceptOperation(current.deleteRequestOperation, current.selection) {
            it.withDeleteConfirmation(current.selection, requested).copy(deleteRequestOperation = null)
        }

        assertTrue(accepted)
        assertEquals(current.copy(deleteConfirmation = requested, deleteRequestOperation = null), state.value)
    }

    @Test
    fun currentDeleteOperationAcceptsCompletionAndClearsDialog() {
        val current = populatedInteraction()
        val state = MutableStateFlow(current)

        val accepted = state.acceptOperation(current.deleteOperation!!, current.selection) {
            it.copy(deleteConfirmation = null, deleteOperation = null)
        }

        assertTrue(accepted)
        assertEquals(current.copy(deleteConfirmation = null, deleteOperation = null), state.value)
    }

    @Test
    fun matchingSaveTokenWithDifferentEditorTargetRejectsWithoutTransform() {
        val current = populatedInteraction().copy(editor = editor("different-editor"))
        val state = MutableStateFlow(current)

        val accepted = state.acceptOperation(current.saveOperation!!, current.selection) {
            error("A different editor must not accept this save completion")
        }

        assertFalse(accepted)
        assertSame(current, state.value)
    }

    @Test
    fun matchingDeleteTokenWithDifferentConfirmationTargetRejectsWithoutTransform() {
        val current = populatedInteraction().copy(deleteConfirmation = confirmation("different-delete"))
        val state = MutableStateFlow(current)

        val accepted = state.acceptOperation(current.deleteOperation!!, current.selection) {
            error("A different confirmation must not accept this delete completion")
        }

        assertFalse(accepted)
        assertSame(current, state.value)
    }

    @Test
    fun successfulOrMissingSaveClosesEditorAndReturnsToItsOrigin() {
        for (origin in MeasurementEditorOrigin.entries) {
            for (result in listOf(MeasurementMutationResult.Success, MeasurementMutationResult.NotFound)) {
                val current = populatedInteraction().copy(
                    navigation = MeasurementsNavigationState().showEditor(origin),
                )

                val completed = current.afterSaveCompletion(result)

                assertEquals(
                    current.copy(
                        navigation = MeasurementsNavigationState(
                            destination = origin.destination,
                            editorOrigin = origin,
                        ),
                        editor = null,
                        saveOperation = null,
                    ),
                    completed,
                )
            }
        }
    }

    @Test
    fun invalidSaveKeepsDraftAndNavigationAndAllowsRetry() {
        val current = populatedInteraction()

        val completed = current.afterSaveCompletion(MeasurementMutationResult.Invalid)

        assertEquals(
            current.copy(editor = current.editor!!.copy(isSaving = false), saveOperation = null),
            completed,
        )
        assertSame(current.editor.draft, completed.editor!!.draft)
        assertSame(current.navigation, completed.navigation)
    }

    @Test
    fun staleDeleteOperationCannotAttachConfirmationToNewAccount() {
        val confirmation = MeasurementDeleteConfirmation(
            measurementId = "old-measurement",
            measuredAtEpochSecond = 1L,
            weightKg = 70.0,
        )
        val current = MeasurementsInteractionState(
            selection = AccountSelection(AccountId("account-b"), 1L),
            navigation = MeasurementsNavigationState().showHistory(),
        )

        val rejected = current.withDeleteConfirmation(
            ownerSelection = AccountSelection(AccountId("account-a")),
            confirmation = confirmation,
        )

        assertEquals(current, rejected)
        assertEquals(null, rejected.deleteConfirmation)
    }

    @Test
    fun delayedSaveFromOldAccountCannotCloseReturnedAccountsNewEditorOrEmitEffect() {
        val accountA = AccountId("account-a")
        val selection = AccountSelection(accountA)
        val oldOperation = MeasurementOperationToken(selection, "same-id", 1L)
        val newOperation = MeasurementOperationToken(selection, "same-id", 2L)
        val newEditor = editor("same-id").copy(isSaving = true)
        val state = MutableStateFlow(
            MeasurementsInteractionState(
                selection = selection,
                navigation = MeasurementsNavigationState()
                    .showHistory()
                    .showEditor(MeasurementEditorOrigin.HISTORY),
                editor = newEditor,
                saveOperation = newOperation,
            ),
        )

        val accepted = state.acceptOperation(oldOperation, selection) {
            it.afterSaveCompletion(MeasurementMutationResult.Success)
        }

        assertFalse(accepted)
        assertEquals(newEditor, state.value.editor)
        assertEquals(newOperation, state.value.saveOperation)
        assertEquals(MeasurementsDestination.EDITOR, state.value.navigation.destination)
    }

    @Test
    fun delayedDeleteRequestAfterAccountSwitchCannotOpenDialogOrEmitEffect() {
        val accountA = AccountId("account-a")
        val selectionA = AccountSelection(accountA)
        val selectionB = AccountSelection(AccountId("account-b"), 1L)
        val oldOperation = MeasurementOperationToken(selectionA, "same-id", 1L)
        val state = MutableStateFlow(
            MeasurementsInteractionState(
                selection = selectionA,
                deleteRequestOperation = oldOperation,
            ).normalizedFor(selectionB),
        )

        val accepted = state.acceptOperation(oldOperation, selectionB) {
            it.copy(
                deleteConfirmation = confirmation("same-id"),
                deleteRequestOperation = null,
            )
        }

        assertFalse(accepted)
        assertEquals(AccountId("account-b"), state.value.accountId)
        assertEquals(null, state.value.deleteConfirmation)
    }

    @Test
    fun delayedDeleteAfterReturnCannotClearNewConfirmationForSameMeasurement() {
        val accountA = AccountId("account-a")
        val selection = AccountSelection(accountA)
        val oldOperation = MeasurementOperationToken(selection, "same-id", 1L)
        val newOperation = MeasurementOperationToken(selection, "same-id", 2L)
        val newConfirmation = confirmation("same-id").copy(isDeleting = true)
        val state = MutableStateFlow(
            MeasurementsInteractionState(
                selection = selection,
                deleteConfirmation = newConfirmation,
                deleteOperation = newOperation,
            ),
        )

        val accepted = state.acceptOperation(oldOperation, selection) {
            it.copy(deleteConfirmation = null, deleteOperation = null)
        }

        assertFalse(accepted)
        assertEquals(newConfirmation, state.value.deleteConfirmation)
        assertEquals(newOperation, state.value.deleteOperation)
    }

    @Test
    fun rawOldOperationIsNormalizedAndRejectedByAuthoritativeAccountWithoutObserverCallback() {
        val accountA = AccountId("account-a")
        val accountB = AccountId("account-b")
        val selectionA = AccountSelection(accountA)
        val selectionB = AccountSelection(accountB, 1L)
        val operation = MeasurementOperationToken(selectionA, "same-id", 1L)
        val editor = editor("same-id").copy(isSaving = true)
        val state = MutableStateFlow(
            MeasurementsInteractionState(
                selection = selectionA,
                navigation = MeasurementsNavigationState()
                    .showHistory()
                    .showEditor(MeasurementEditorOrigin.HISTORY),
                editor = editor,
                saveOperation = operation,
            ),
        )
        var effectApplied = false

        val accepted = state.acceptOperation(operation, selectionB) {
            effectApplied = true
            it.afterSaveCompletion(MeasurementMutationResult.Success)
        }

        assertFalse(accepted)
        assertFalse(effectApplied)
        assertEquals(accountB, state.value.accountId)
        assertEquals(null, state.value.editor)
        assertEquals(null, state.value.saveOperation)
        assertEquals(MeasurementsDestination.HISTORY, state.value.navigation.destination)
    }

    @Test
    fun synchronousAccountPublicationInvalidatesOldTokenAcrossReturnToSameAccount() {
        val accountA = AccountId("account-a")
        val accountB = AccountId("account-b")
        val selectionA = AccountSelection(accountA)
        val operation = MeasurementOperationToken(selectionA, "same-id", 1L)
        val state = MutableStateFlow(
            MeasurementsInteractionState(
                selection = selectionA,
                editor = editor("same-id").copy(isSaving = true),
                saveOperation = operation,
            ),
        )
        val coordinator = AccountSelectionCoordinator()
        coordinator.select(accountA)

        state.value = state.value.normalizedFor(coordinator.select(accountB))
        assertEquals(accountB, state.value.accountId)
        assertEquals(accountB, coordinator.selection.value.accountId)
        state.value = state.value.normalizedFor(coordinator.select(accountA))

        assertEquals(accountA, state.value.accountId)
        assertEquals(accountA, coordinator.selection.value.accountId)
        assertEquals(null, state.value.editor)
        assertEquals(null, state.value.saveOperation)
        assertFalse(state.acceptOperation(operation, coordinator.selection.value) { it })
    }

    @Test
    fun latestDeleteRequestPreservesConfirmationData() {
        val value = measurement(id = "latest")
        assertEquals(
            MeasurementDeleteRequest.Confirm(
                confirmation = com.palixander.weightogether.measurements.MeasurementDeleteConfirmation(
                    measurementId = value.id,
                    measuredAtEpochSecond = value.measuredAtEpochSecond,
                    weightKg = value.weightKg,
                ),
            ),
            measurementDeleteRequest(
                id = "latest",
                measurements = listOf(value),
            ),
        )
    }

    @Test
    fun ordinaryDeleteRequestPreservesConfirmationData() {
        val value = measurement(id = "previous")

        assertEquals(
            MeasurementDeleteRequest.Confirm(
                confirmation = com.palixander.weightogether.measurements.MeasurementDeleteConfirmation(
                    measurementId = value.id,
                    measuredAtEpochSecond = value.measuredAtEpochSecond,
                    weightKg = value.weightKg,
                ),
            ),
            measurementDeleteRequest(
                id = value.id,
                measurements = listOf(value),
            ),
        )
    }

    @Test
    fun missingDeleteRequestDoesNotCreateConfirmation() {
        assertEquals(
            MeasurementDeleteRequest.NotFound,
            measurementDeleteRequest(
                id = "missing",
                measurements = listOf(measurement(id = "existing")),
            ),
        )
    }

    @Test
    fun successfulDeleteUsesRequiredSnackbarMessage() {
        assertEquals(
            com.palixander.weightogether.ui.text.uiText(R.string.message_measurement_deleted_locally),
            measurementDeleteResultMessage(MeasurementMutationResult.Success),
        )
    }

    @Test
    fun historyFlagsDoNotInferManualEditFromLocalOnlySyncStatus() {
        val accountLocal = measurement(id = "account-local").copy(
            externalSyncPolicy = ExternalSyncPolicy.ACCOUNT_LOCAL.name,
            healthConnectStatus = "LOCAL_ONLY",
        ).toMeasurementUiItem(false)

        val userLocal = measurement(id = "user-local").copy(
            externalSyncPolicy = ExternalSyncPolicy.USER_LOCAL.name,
            healthConnectStatus = "SYNCED",
        ).toMeasurementUiItem(false)

        assertFalse(accountLocal.isManuallyEdited)
        assertTrue(accountLocal.isLocalOnly)
        assertTrue(userLocal.isManuallyEdited)
        assertFalse(userLocal.isLocalOnly)
    }

    @Test
    fun historyMismatchMapsSnapshotDivergenceIndependentlyFromManualEdit() {
        val original = measurement(id = "mismatch")
        val syncedSnapshot = original.currentCalculatedValuesSnapshot(
            ExternalSyncDestination.HEALTH_CONNECT,
        )!!.encode()

        val item = original.copy(
            externalSyncPolicy = ExternalSyncPolicy.USER_LOCAL.name,
            healthConnectSyncedCalculatedValues = syncedSnapshot,
            bodyFatPercent = original.bodyFatPercent!! + 1.0,
        ).toMeasurementUiItem(false)

        assertTrue(item.isManuallyEdited)
        assertTrue(item.hasProfileSyncMismatch)
        assertEquals(
            com.palixander.weightogether.measurements.MeasurementSyncPresentationState.PENDING,
            item.sync.state,
        )
    }

    @Test
    fun finalizedProjectionKeepsPendingPresentationKeyAndUsesRowIdForMutations() {
        val item = measurement(id = "measurement-row").copy(
            sourcePendingId = "pending-stable",
        ).toMeasurementUiItem(false)

        assertEquals("pending-stable", item.presentationKey)
        assertEquals(PendingMeasurementId("pending-stable"), item.sourcePendingId)
        assertEquals("measurement-row", item.finalMeasurementId)
        assertEquals("measurement-row", item.mutationId)
        assertFalse(item.isPreliminary)
        assertTrue(item.canEdit)
        assertTrue(item.canDelete)
        assertTrue(item.canSync)
    }

    @Test
    fun immediatePreliminaryUsesStableKeyAndInMemoryFullComposition() {
        val pending = pending(id = "pending-live", hasImpedance = true)
        val account = account("account-a")

        val item = buildMeasurementPresentationItems(
            source = AccountMeasurementPresentationSource(
                preliminary = listOf(pending),
                account = account,
            ),
            now = pending.enqueuedAt,
            preliminaryComposition = { value, _ -> composition(value) },
        ).single()

        assertEquals("pending-live", item.presentationKey)
        assertEquals(PendingMeasurementId("pending-live"), item.sourcePendingId)
        assertTrue(item.isPreliminary)
        assertFalse(item.isReadyForDecision)
        assertFalse(item.canEdit)
        assertFalse(item.canDelete)
        assertFalse(item.canRetry)
        assertFalse(item.canSync)
        assertEquals(22.9, item.values.bmi!!, 0.0)
        assertEquals(com.palixander.weightogether.measurements.MeasurementUiType.FULL, item.type)
    }

    @Test
    fun weightOnlyPreliminaryUpgradesInPlaceWhenFullAggregateArrives() {
        val account = account("account-a")
        val weightOnly = pending(id = "pending-upgrade", hasImpedance = false)
        val full = weightOnly.copy(hasImpedance = true, impedanceOhm = 500)

        fun project(value: PendingMeasurement) = buildMeasurementPresentationItems(
            source = AccountMeasurementPresentationSource(listOf(), listOf(value), account),
            now = value.enqueuedAt,
            preliminaryComposition = { pending, _ ->
                pending.takeIf { it.hasImpedance }?.let(::composition)
            },
        ).single()

        val before = project(weightOnly)
        val after = project(full)
        assertEquals(before.presentationKey, after.presentationKey)
        assertTrue(before.isWeightOnly)
        assertFalse(after.isWeightOnly)
        assertEquals(22.9, after.values.bmi!!, 0.0)
    }

    @Test
    fun finalizedReplacementSuppressesTemporaryPendingDuplicateAndKeepsOrdering() {
        val pending = pending(id = "pending-replaced", hasImpedance = true)
        val final = measurement(id = "final-row").copy(
            measuredAtEpochSecond = pending.measuredAt.epochSecond,
            sourcePendingId = pending.id.value,
        )
        val older = measurement(id = "older").copy(measuredAtEpochSecond = 1L)

        val items = buildMeasurementPresentationItems(
            source = AccountMeasurementPresentationSource(
                finalized = listOf(older, final),
                preliminary = listOf(pending),
                account = account("account-a"),
            ),
            now = pending.finalizeAfter,
            preliminaryComposition = { value, _ -> composition(value) },
        )

        assertEquals(listOf("pending-replaced", "older"), items.map { it.presentationKey })
        assertEquals("final-row", items.first().mutationId)
        assertFalse(items.first().isPreliminary)
    }

    @Test
    fun accountScopedSourcesMovePreliminaryWithoutLeakingAcrossSelection() {
        val pending = pending(id = "pending-move", hasImpedance = true)
        val first = buildMeasurementPresentationItems(
            AccountMeasurementPresentationSource(
                preliminary = listOf(pending),
                account = account("account-a"),
            ),
            pending.enqueuedAt,
        ) { value, _ -> composition(value) }
        val second = buildMeasurementPresentationItems(
            AccountMeasurementPresentationSource(account = account("account-b")),
            pending.enqueuedAt,
        ) { value, _ -> composition(value) }

        assertEquals(listOf("pending-move"), first.map { it.presentationKey })
        assertTrue(second.isEmpty())
    }

    @Test
    fun preliminaryUpdatesDoNotInvalidateFinalizedPresentationInput() = runBlocking {
        val account = account("account-a")
        val initialSource = AccountMeasurementPresentationSource(
            finalized = listOf(measurement(id = "final-existing")),
            account = account,
        )
        val initial = AccountSelectionScopedLoad(
            selection = "account-a",
            load = AccountScopedLoad.Loaded(initialSource),
        )
        val weightOnly = pending(id = "pending-live", hasImpedance = false)
        val full = weightOnly.copy(hasImpedance = true, impedanceOhm = 500)
        val finalized = measurement(id = "final-live").copy(sourcePendingId = weightOnly.id.value)

        val inputs = flowOf(
            initial,
            initial.copy(
                load = AccountScopedLoad.Loaded(
                    initialSource.copy(
                        preliminary = listOf(weightOnly),
                    ),
                ),
            ),
            initial.copy(
                load = AccountScopedLoad.Loaded(
                    initialSource.copy(
                        preliminary = listOf(full),
                    ),
                ),
            ),
            initial.copy(
                load = AccountScopedLoad.Loaded(
                    initialSource.copy(
                        finalized = listOf(finalized, measurement(id = "final-existing")),
                    ),
                ),
            ),
        ).withoutPreliminaryUpdates().toList()

        assertEquals(2, inputs.size)
        assertEquals(
            listOf("final-existing"),
            (inputs.first().load as AccountScopedLoad.Loaded).value.finalized.map { it.id },
        )
        assertEquals(
            listOf("final-live", "final-existing"),
            (inputs.last().load as AccountScopedLoad.Loaded).value.finalized.map { it.id },
        )
    }

    private fun measurementSelection(account: Account, epoch: Long) = MeasurementAccountSelection(
        selection = AccountSelection(account.id, epoch),
        selector = AccountSelectorUiState(
            accounts = listOf(account),
            selectedAccountId = account.id,
            primaryAccountId = account.id,
        ),
    )

    private fun measurementLoad(selection: MeasurementAccountSelection, account: Account) =
        AccountSelectionScopedLoad(
            selection = selection,
            load = AccountScopedLoad.Loaded(AccountMeasurementPresentationSource(account = account)),
        )

    private fun measurementPresentation(
        selection: MeasurementAccountSelection,
        item: com.palixander.weightogether.measurements.MeasurementUiItem,
    ) = MeasurementsPresentation(
        loadState = AccountScopedLoad.Loaded(AccountMeasurementPresentationSource()),
        accountSelection = selection,
        items = listOf(item),
        summary = null,
        homeKgChart = buildHomeKgChartUiState(listOf(item)),
    )

    @Test
    fun preliminaryToFinalizedTransitionKeepsPresentationIdentityWithoutDuplicate() {
        val pending = pending(id = "pending-transition", hasImpedance = true)
        val preliminaryItems = mergePreliminaryMeasurementPresentationItems(
            finalizedItems = emptyList(),
            preliminary = listOf(pending),
            account = account("account-a"),
            now = pending.enqueuedAt,
            preliminaryComposition = { value, _ -> composition(value) },
        )
        val finalizedItem = measurement(id = "final-transition").copy(
            sourcePendingId = pending.id.value,
        ).toMeasurementUiItem(false)
        val transitionedItems = mergePreliminaryMeasurementPresentationItems(
            finalizedItems = listOf(finalizedItem),
            preliminary = listOf(pending),
            account = account("account-a"),
            now = pending.finalizeAfter,
            preliminaryComposition = { value, _ -> composition(value) },
        )

        assertEquals("pending-transition", preliminaryItems.single().presentationKey)
        assertTrue(preliminaryItems.single().isPreliminary)
        assertEquals("pending-transition", transitionedItems.single().presentationKey)
        assertFalse(transitionedItems.single().isPreliminary)
        assertEquals("final-transition", transitionedItems.single().mutationId)
    }

    @Test
    fun unassignedQueueImmediatelyIncludesNullProvisionalAndExcludesAssignedPreliminary() {
        val unassigned = pending(id = "pending-unassigned", hasImpedance = false)
        val assigned = pending(id = "pending-assigned", hasImpedance = true).copy(
            provisionalAccountId = AccountId("account-a"),
        )

        assertEquals(
            listOf(unassigned),
            unassignedPendingMeasurements(listOf(assigned, unassigned)),
        )
    }

    @Test
    fun referenceContextUsesSavedHeightAndCurrentOwnerSexAndBirthDate() {
        val owner = account("owner").copy(
            profile = AccountProfile.Complete(
                heightCm = 190.0,
                birthDate = LocalDate.of(1990, 6, 12),
                sex = Sex.FEMALE,
            ),
        )
        val result = measurementReferenceContext(
            values = measurementValues(),
            measuredAt = Instant.parse("2026-08-15T12:42:00Z"),
            ratingHeightCm = 168.5,
            account = owner,
            zoneId = ZoneOffset.UTC,
        )

        assertEquals(168.5, result.context.heightCm)
        assertEquals(Sex.FEMALE, result.context.sex)
        assertEquals(LocalDate.of(1990, 6, 12), result.context.birthDate)
        assertEquals(36, result.age)
    }

    @Test
    fun referenceContextTreatsBirthDateAfterHistoricalMeasurementAsMissing() {
        val result = measurementReferenceContext(
            values = measurementValues(),
            measuredAt = Instant.parse("1980-08-15T12:42:00Z"),
            ratingHeightCm = 168.5,
            account = account("owner"),
            zoneId = ZoneOffset.UTC,
        )

        assertEquals(null, result.context.birthDate)
        assertEquals(null, result.age)
        assertEquals(168.5, result.context.heightCm)
    }

    @Test
    fun measurementUiItemCommentIsPreserved() {
        val stored = measurement(id = "test").copy(comment = "saved comment")
        val item = stored.toMeasurementUiItem(false)
        assertEquals("saved comment", item.comment)
    }

    @Test
    fun measurementUiItemWithoutCommentKeepsNullComment() {
        val item = measurement(id = "test").toMeasurementUiItem(false)
        assertNull(item.comment)
    }

    @Test
    fun editorCommentFromStoredMeasurementIsPreserved() {
        val editorState = editor("target").copy(comment = "saved comment")
        assertEquals("saved comment", editorState.comment)
    }

    @Test
    fun saveEditorChangesPersistsChangedValuesAndCommentTogether() = runBlocking {
        val dao = FakeMeasurementDao()
        val scheduler = FakeSyncScheduler()
        val repository = measurementRepository(dao, scheduler)
        val original = measurement(id = "full-changed").copy(comment = "old")
        dao.values[original.id] = original

        val result = saveEditorChanges(
            repository = repository,
            id = original.id,
            values = measurementValues().copy(weightKg = 69.25),
            rawComment = "  after   jog  ",
            isWeightOnly = false,
        )

        assertEquals(MeasurementMutationResult.Success, result)
        val stored = dao.values.getValue(original.id)
        assertEquals(69.25, stored.weightKg, 0.0)
        assertEquals("after jog", stored.comment)
        assertEquals(SyncStatus.LOCAL_ONLY.name, stored.healthConnectStatus)
        assertEquals(ExternalSyncPolicy.USER_LOCAL.name, stored.externalSyncPolicy)
        assertEquals(listOf(original.id), scheduler.cancelled)
        assertTrue(scheduler.enqueued.isEmpty())
    }

    @Test
    fun saveEditorChangesWithUnchangedValuesUpdatesOnlyCommentWithoutManualEdit() = runBlocking {
        val dao = FakeMeasurementDao()
        val scheduler = FakeSyncScheduler()
        val repository = measurementRepository(dao, scheduler)
        val original = measurement(id = "full-unchanged").copy(
            comment = "old",
            healthConnectStatus = SyncStatus.SYNCED.name,
            externalSyncPolicy = ExternalSyncPolicy.AUTO.name,
        )
        dao.values[original.id] = original

        val updated = saveEditorChanges(
            repository = repository,
            id = original.id,
            values = measurementValues(),
            rawComment = "  after   jog  ",
            isWeightOnly = false,
        )

        assertEquals(MeasurementMutationResult.Success, updated)
        assertEquals(original.copy(comment = "after jog"), dao.values.getValue(original.id))
        assertTrue(scheduler.cancelled.isEmpty())
        assertTrue(scheduler.enqueued.isEmpty())

        val clearedByNull = saveEditorChanges(
            repository = repository,
            id = original.id,
            values = measurementValues(),
            rawComment = null,
            isWeightOnly = false,
        )

        assertEquals(MeasurementMutationResult.Success, clearedByNull)
        assertEquals(original.copy(comment = null), dao.values.getValue(original.id))

        val noted = saveEditorChanges(
            repository = repository,
            id = original.id,
            values = measurementValues(),
            rawComment = "note",
            isWeightOnly = false,
        )

        assertEquals(MeasurementMutationResult.Success, noted)
        assertEquals(original.copy(comment = "note"), dao.values.getValue(original.id))

        val clearedByBlanks = saveEditorChanges(
            repository = repository,
            id = original.id,
            values = measurementValues(),
            rawComment = "   ",
            isWeightOnly = false,
        )

        assertEquals(MeasurementMutationResult.Success, clearedByBlanks)
        assertEquals(original.copy(comment = null), dao.values.getValue(original.id))
        assertTrue(scheduler.cancelled.isEmpty())
        assertTrue(scheduler.enqueued.isEmpty())
    }

    @Test
    fun saveEditorChangesRejectsOverlongCommentWithoutMutatingRow() = runBlocking {
        val dao = FakeMeasurementDao()
        val scheduler = FakeSyncScheduler()
        val repository = measurementRepository(dao, scheduler)
        val original = measurement(id = "full-overlong").copy(comment = "old")
        dao.values[original.id] = original

        val result = saveEditorChanges(
            repository = repository,
            id = original.id,
            values = measurementValues().copy(weightKg = 69.25),
            rawComment = "x".repeat(201),
            isWeightOnly = false,
        )

        assertEquals(MeasurementMutationResult.Invalid, result)
        assertEquals(original, dao.values.getValue(original.id))
        assertTrue(scheduler.cancelled.isEmpty())
        assertTrue(scheduler.enqueued.isEmpty())
    }

    @Test
    fun saveEditorChangesWeightOnlyPersistsWeightAndComment() = runBlocking {
        val dao = FakeMeasurementDao()
        val scheduler = FakeSyncScheduler()
        val repository = measurementRepository(dao, scheduler)
        val original = weightOnlyMeasurement(id = "weight-only-changed").copy(comment = "old")
        dao.values[original.id] = original

        val result = saveEditorChanges(
            repository = repository,
            id = original.id,
            values = measurementValues().copy(weightKg = 69.25),
            rawComment = "  after   jog  ",
            isWeightOnly = true,
        )

        assertEquals(MeasurementMutationResult.Success, result)
        val stored = dao.values.getValue(original.id)
        assertEquals(69.25, stored.weightKg, 0.0)
        assertEquals("after jog", stored.comment)
        assertEquals(SyncStatus.LOCAL_ONLY.name, stored.healthConnectStatus)
        assertEquals(ExternalSyncPolicy.USER_LOCAL.name, stored.externalSyncPolicy)
        assertEquals(listOf(original.id), scheduler.cancelled)
        assertTrue(scheduler.enqueued.isEmpty())
    }

    @Test
    fun saveEditorChangesWeightOnlyCommentOnlyDoesNotMarkEdited() = runBlocking {
        val dao = FakeMeasurementDao()
        val scheduler = FakeSyncScheduler()
        val repository = measurementRepository(dao, scheduler)
        val original = weightOnlyMeasurement(id = "weight-only-unchanged").copy(
            comment = "old",
            healthConnectStatus = SyncStatus.SYNCED.name,
            externalSyncPolicy = ExternalSyncPolicy.AUTO.name,
        )
        dao.values[original.id] = original

        val result = saveEditorChanges(
            repository = repository,
            id = original.id,
            values = measurementValues().copy(weightKg = original.weightKg),
            rawComment = "  note  ",
            isWeightOnly = true,
        )

        assertEquals(MeasurementMutationResult.Success, result)
        assertEquals(original.copy(comment = "note"), dao.values.getValue(original.id))
        assertTrue(scheduler.cancelled.isEmpty())
        assertTrue(scheduler.enqueued.isEmpty())
    }

    @Test
    fun applyEditorCommentKeepsTypedSpacesAndOverlongDraft() {
        val editorState = editor("target").copy(comment = "hello")

        val withTrailingSpace = applyEditorComment(editorState, "target", "hello ")
        assertEquals("hello ", withTrailingSpace?.comment)

        val overlong = "x".repeat(201)
        val withOverlong = applyEditorComment(editorState, "target", overlong)
        assertEquals(overlong, withOverlong?.comment)
        assertFalse(withOverlong!!.canSave)

        assertEquals(editorState, applyEditorComment(editorState, "other-id", "changed"))
        assertEquals("hello", applyEditorComment(editorState, "other-id", "changed")?.comment)

        val saving = editorState.copy(isSaving = true)
        assertEquals(saving, applyEditorComment(saving, "target", "changed"))
        assertEquals("hello", applyEditorComment(saving, "target", "changed")?.comment)

        assertNull(applyEditorComment(null, "target", "changed"))
    }

    @Test
    fun saveSummaryCommentUpdatesLatestFinalizedMeasurementCommentOnly() = runBlocking {
        val dao = FakeMeasurementDao()
        val scheduler = FakeSyncScheduler()
        val repository = measurementRepository(dao, scheduler)
        val original = measurement(id = "latest-final").copy(
            comment = "old",
            healthConnectStatus = SyncStatus.SYNCED.name,
            externalSyncPolicy = ExternalSyncPolicy.AUTO.name,
        )
        dao.values[original.id] = original
        val finalizedState = MeasurementsUiState(
            isLoading = false,
            summary = MeasurementSummaryPresentation(
                latest = original.toMeasurementUiItem(false),
                previous = null,
                weightDeltaKg = null,
                keyMetrics = emptyList(),
                additionalMetrics = emptyList(),
            ),
        )

        val result = saveSummaryComment(repository, finalizedState, "  note  ")

        assertEquals(MeasurementMutationResult.Success, result)
        assertEquals(original.copy(comment = "note"), dao.values.getValue(original.id))
        assertTrue(scheduler.cancelled.isEmpty())
        assertTrue(scheduler.enqueued.isEmpty())

        val noSummaryDao = FakeMeasurementDao()
        val noSummaryScheduler = FakeSyncScheduler()
        val noSummaryRepository = measurementRepository(noSummaryDao, noSummaryScheduler)
        noSummaryDao.values[original.id] = original

        val noSummaryResult = saveSummaryComment(
            noSummaryRepository,
            MeasurementsUiState(isLoading = false),
            "note",
        )

        assertNull(noSummaryResult)
        assertEquals(original, noSummaryDao.values.getValue(original.id))
        assertTrue(noSummaryScheduler.cancelled.isEmpty())
        assertTrue(noSummaryScheduler.enqueued.isEmpty())

        val preliminaryDao = FakeMeasurementDao()
        val preliminaryScheduler = FakeSyncScheduler()
        val preliminaryRepository = measurementRepository(preliminaryDao, preliminaryScheduler)
        preliminaryDao.values[original.id] = original
        val preliminaryItem = pending(id = "pending-latest", hasImpedance = false)
            .toPreliminaryMeasurementUiItem(now = Instant.ofEpochSecond(101))
        assertNull(preliminaryItem.finalMeasurementId)
        val preliminaryState = MeasurementsUiState(
            isLoading = false,
            summary = MeasurementSummaryPresentation(
                latest = preliminaryItem,
                previous = null,
                weightDeltaKg = null,
                keyMetrics = emptyList(),
                additionalMetrics = emptyList(),
            ),
        )

        val preliminaryResult = saveSummaryComment(preliminaryRepository, preliminaryState, "note")

        assertNull(preliminaryResult)
        assertEquals(original, preliminaryDao.values.getValue(original.id))
        assertTrue(preliminaryScheduler.cancelled.isEmpty())
        assertTrue(preliminaryScheduler.enqueued.isEmpty())
    }

    @Test
    fun measurementUpdateResultMessageMapsAllResults() {
        assertEquals(
            uiText(R.string.message_measurement_updated_locally),
            measurementUpdateResultMessage(MeasurementMutationResult.Success),
        )
        assertEquals(
            uiText(R.string.message_measurement_already_deleted),
            measurementUpdateResultMessage(MeasurementMutationResult.NotFound),
        )
        assertEquals(
            uiText(R.string.error_check_entered_values),
            measurementUpdateResultMessage(MeasurementMutationResult.Invalid),
        )
    }
}

private fun populatedInteraction(): MeasurementsInteractionState {
    val selection = AccountSelection(AccountId("account-a"))
    return MeasurementsInteractionState(
        scrollToMeasurementId = "scroll-target",
        selection = selection,
        navigation = MeasurementsNavigationState().showEditor(MeasurementEditorOrigin.HISTORY),
        editor = editor("save-target").copy(isSaving = true),
        deleteConfirmation = confirmation("delete-target").copy(isDeleting = true),
        pendingClearConfirmation = PendingClearConfirmation(count = 3, isClearing = true),
        saveOperation = MeasurementOperationToken(selection, "save-target", 1L),
        deleteRequestOperation = MeasurementOperationToken(selection, "request-target", 2L),
        deleteOperation = MeasurementOperationToken(selection, "delete-target", 3L),
    )
}

private fun editor(id: String) = MeasurementEditorState(
    measurementId = id,
    measuredAtEpochSecond = 1L,
    draft = MeasurementEditorDraft.fromWeight(70.0),
    type = MeasurementUiType.WEIGHT_ONLY,
)

private fun confirmation(id: String) = MeasurementDeleteConfirmation(
    measurementId = id,
    measuredAtEpochSecond = 1L,
    weightKg = 70.0,
)

private fun account(id: String) = Account(
    id = AccountId(id),
    displayName = id,
    profile = AccountProfile.Complete(175.0, LocalDate.of(1990, 1, 1), Sex.MALE),
    createdAt = Instant.EPOCH,
    updatedAt = Instant.EPOCH,
)

private fun pending(id: String, hasImpedance: Boolean) = PendingMeasurement(
    id = PendingMeasurementId(id),
    deviceAddress = "AA:BB:CC:DD:EE:FF",
    measuredAt = Instant.ofEpochSecond(100),
    weightKg = 70.0,
    impedanceOhm = if (hasImpedance) 500 else 0,
    isStable = true,
    hasImpedance = hasImpedance,
    rawPayload = byteArrayOf(1),
    deduplicationHash = "hash-$id",
    enqueuedAt = Instant.ofEpochSecond(101),
)

private fun composition(pending: PendingMeasurement) = BodyComposition(
    measurementId = "preview-only",
    deviceAddress = pending.deviceAddress,
    measuredAt = pending.measuredAt,
    weightKg = pending.weightKg,
    impedanceOhm = pending.impedanceOhm,
    bmi = 22.9,
    bodyFatPercent = 20.0,
    bodyFatMassKg = 14.0,
    waterPercent = 55.0,
    waterMassKg = 38.5,
    muscleMassKg = 40.0,
    skeletalMuscleMassKg = 20.0,
    boneMassKg = 3.0,
    proteinPercent = 18.0,
    proteinMassKg = 12.6,
    visceralFatLevel = 7.0,
    basalMetabolicRateKcal = 1_500.0,
    metabolicAge = 35,
    leanBodyMassKg = 56.0,
    algorithmVersion = "preview",
)

private fun measurement(id: String) = MeasurementEntity(
    id = id,
    deviceAddress = "AA:BB:CC:DD:EE:FF",
    measuredAtEpochSecond = 1L,
    rawPayloadHex = "010203",
    weightKg = 70.0,
    impedanceOhm = 500,
    bmi = 22.9,
    bodyFatPercent = 20.0,
    bodyFatMassKg = 14.0,
    waterPercent = 55.0,
    waterMassKg = 38.5,
    muscleMassKg = 40.0,
    skeletalMuscleMassKg = 20.0,
    boneMassKg = 3.0,
    proteinPercent = 18.0,
    proteinMassKg = 12.6,
    visceralFatLevel = 7.0,
    basalMetabolicRateKcal = 1_500.0,
    metabolicAge = 35,
    leanBodyMassKg = 56.0,
    algorithmVersion = "test-v1",
)

private fun measurementValues() = MeasurementUiValues(
    weightKg = 70.0,
    impedanceOhm = 500,
    bmi = 22.9,
    bodyFatPercent = 20.0,
    bodyFatMassKg = 14.0,
    waterPercent = 55.0,
    waterMassKg = 38.5,
    muscleMassKg = 40.0,
    skeletalMuscleMassKg = 20.0,
    boneMassKg = 3.0,
    proteinPercent = 18.0,
    proteinMassKg = 12.6,
    visceralFatLevel = 7.0,
    basalMetabolicRateKcal = 1_500.0,
    metabolicAge = 35,
    leanBodyMassKg = 56.0,
)

private fun measurementRepository(
    dao: FakeMeasurementDao,
    scheduler: FakeSyncScheduler,
) = MeasurementRepository(
    dao = dao,
    profileProvider = { UserProfile(175.0, LocalDate.of(1990, 1, 1), Sex.MALE) },
    calculator = BodyCompositionCalculator(ZoneId.of("UTC")),
    syncScheduler = scheduler,
)

private fun weightOnlyMeasurement(id: String) = measurement(id).copy(
    measurementType = MeasurementType.WEIGHT_ONLY,
    impedanceOhm = null,
    bmi = null,
    bodyFatPercent = null,
    bodyFatMassKg = null,
    waterPercent = null,
    waterMassKg = null,
    muscleMassKg = null,
    skeletalMuscleMassKg = null,
    boneMassKg = null,
    proteinPercent = null,
    proteinMassKg = null,
    visceralFatLevel = null,
    basalMetabolicRateKcal = null,
    metabolicAge = null,
    leanBodyMassKg = null,
    algorithmVersion = null,
)
