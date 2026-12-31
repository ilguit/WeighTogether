package com.palixander.weightogether

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.palixander.weightogether.charts.ChartsScreen
import com.palixander.weightogether.changelog.ChangelogScreen
import com.palixander.weightogether.backup.BackupImportMode
import com.palixander.weightogether.core.Sex
import com.palixander.weightogether.measurements.MeasurementsCallbacks
import com.palixander.weightogether.measurements.MeasurementsDestination
import com.palixander.weightogether.measurements.MeasurementsScreen
import com.palixander.weightogether.measurements.MeasurementsUiState
import com.palixander.weightogether.measurements.MeasurementsUiEvent
import com.palixander.weightogether.ui.components.ScaleSyncIconButton
import com.palixander.weightogether.ui.accounts.AccountManagementCallbacks
import com.palixander.weightogether.ui.accounts.AccountSelectorUiState
import com.palixander.weightogether.ui.routing.MeasurementResolverCallbacks
import com.palixander.weightogether.ui.routing.MeasurementResolverDialog
import com.palixander.weightogether.ui.routing.PendingResolverForegroundFallback
import com.palixander.weightogether.ui.routing.PendingResolverReturnDestination
import com.palixander.weightogether.ui.routing.UnsavedMeasurementPreviewDialog
import com.palixander.weightogether.ui.routing.UnsavedPreviewCallbacks
import com.palixander.weightogether.ui.components.ScaleSyncSystemBarBackgrounds
import com.palixander.weightogether.ui.icons.ScaleSyncIcons
import com.palixander.weightogether.ui.theme.ScaleSyncDimensions
import com.palixander.weightogether.ui.theme.ScaleSyncTheme
import com.palixander.weightogether.ui.text.resolve
import com.palixander.weightogether.ui.text.UiText
import com.palixander.weightogether.ui.profiles.PetProfileScreen
import com.palixander.weightogether.ui.profiles.PetHistoryCallbacks
import com.palixander.weightogether.ui.profiles.PetHistoryUiState
import com.palixander.weightogether.ui.profiles.ProfileDestination
import com.palixander.weightogether.ui.profiles.ProfileKey
import com.palixander.weightogether.ui.profiles.ProfileNavigationState
import com.palixander.weightogether.ui.profiles.ProfileSelectionUiState
import com.palixander.weightogether.ui.profiles.HomePetShortcuts
import com.palixander.weightogether.ui.profiles.ProfilePresentation
import com.palixander.weightogether.ui.profiles.ProfileSelectorTestTags
import com.palixander.weightogether.ui.profiles.profileFallbackMessageRes
import com.palixander.weightogether.ui.profiles.ProfileSelector
import com.palixander.weightogether.ui.profiles.buildProfilePresentations
import com.palixander.weightogether.ui.profiles.humanAccountIdForMeasurements
import com.palixander.weightogether.ui.profiles.reconcileProfileNavigation
import com.palixander.weightogether.ui.profiles.reconcileProfileSelection
import kotlinx.coroutines.flow.Flow

internal enum class AppSection(
    val titleRes: Int,
    val icon: ImageVector,
) {
    MEASUREMENTS(R.string.nav_measurements, ScaleSyncIcons.Scale),
    CHARTS(R.string.nav_charts, ScaleSyncIcons.Charts),
    SETTINGS(R.string.nav_settings, ScaleSyncIcons.Settings),
}

internal val defaultAppSection = AppSection.MEASUREMENTS

internal enum class AppDestination {
    ROOT,
    CHANGELOG,
}

internal data class MeasurementsChrome(
    val showTopBar: Boolean,
    val showBottomNavigation: Boolean,
    val contentUsesSafeDrawingInsets: Boolean,
)

internal fun measurementsChromeFor(destination: MeasurementsDestination): MeasurementsChrome =
    when (destination) {
        MeasurementsDestination.SUMMARY -> MeasurementsChrome(
            showTopBar = true,
            showBottomNavigation = true,
            contentUsesSafeDrawingInsets = false,
        )

        MeasurementsDestination.PENDING_QUEUE,
        MeasurementsDestination.HISTORY,
        MeasurementsDestination.EDITOR,
        -> MeasurementsChrome(
            showTopBar = false,
            showBottomNavigation = false,
            contentUsesSafeDrawingInsets = true,
        )
    }

internal fun shellContentUsesFullSafeDrawingInsets(
    manualDraftOpen: Boolean,
    petProfileOpen: Boolean,
    profileEditorOpen: Boolean,
    currentSection: AppSection,
    measurementsChrome: MeasurementsChrome,
): Boolean = manualDraftOpen || petProfileOpen || (
    !profileEditorOpen &&
        currentSection == AppSection.MEASUREMENTS &&
        measurementsChrome.contentUsesSafeDrawingInsets
)

internal object MainScreenTestTags {
    const val TopBar = "main-top-bar"
    const val TopBarTitle = "main-top-bar-title"
    const val SettingsBack = "settings-detail-back"
    const val PendingQueueAction = "measurements-pending-queue-action"
    const val PendingQueueBadge = "measurements-pending-queue-badge"
    const val HistoryAction = "measurements-history-action"
    const val PetMeasurementAction = "measurements-pet-measurement-action"
    const val ExternalSyncAction = "measurements-external-sync-action"
    const val PullToRefresh = "measurements-pull-to-refresh"
    const val PullToRefreshIndicator = "measurements-pull-to-refresh-indicator"
    const val BottomNavigation = "main-bottom-navigation"
    const val SnackbarHost = "main-snackbar-host"
}

internal val ExternalSyncPausedSemanticsKey = SemanticsPropertyKey<Boolean>("ExternalSyncPaused")
internal var SemanticsPropertyReceiver.externalSyncPaused by ExternalSyncPausedSemanticsKey

@Composable
internal fun MainUiEventHandler(
    events: Flow<MainUiEvent>,
    snackbarHostState: SnackbarHostState,
    onPendingResolutionCompleted: (MainUiEvent.PendingResolutionCompleted) -> Unit,
    onPendingDiscardSnackbarResult: (snackbarId: Long, undoRequested: Boolean) -> Unit,
) {
    val resources = LocalContext.current.resources
    val currentResolutionHandler by rememberUpdatedState(onPendingResolutionCompleted)
    val currentDiscardResultHandler by rememberUpdatedState(onPendingDiscardSnackbarResult)
    LaunchedEffect(events, snackbarHostState) {
        events.collect { event ->
            when (event) {
                is MainUiEvent.ShowSnackbar -> snackbarHostState.showSnackbar(
                    event.message.resolve(resources),
                )
                is MainUiEvent.ShowPendingDiscardUndo -> {
                    var resultReported = false
                    try {
                        val result = snackbarHostState.showSnackbar(
                            message = event.message.resolve(resources),
                            actionLabel = event.actionLabel.resolve(resources),
                            withDismissAction = true,
                            duration = SnackbarDuration.Long,
                        )
                        currentDiscardResultHandler(
                            event.snackbarId,
                            result == SnackbarResult.ActionPerformed,
                        )
                        resultReported = true
                    } finally {
                        if (!resultReported) {
                            currentDiscardResultHandler(event.snackbarId, false)
                        }
                    }
                }
                is MainUiEvent.PendingResolutionCompleted ->
                    currentResolutionHandler(event)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScaleSyncApp(
    viewModel: MainViewModel,
    measurementsViewModel: MeasurementsViewModel,
    chartsViewModel: ChartsViewModel,
    healthConnectSystemManagementAvailable: Boolean,
    requestHealthConnectPermissions: () -> Unit,
    openHealthConnectAccessManagement: () -> Unit,
    openBatterySettings: () -> Unit,
    openApplicationSettings: () -> Unit,
    createBackup: () -> Unit,
    openBackup: (BackupImportMode) -> Unit,
) {
    val resources = LocalContext.current.resources
    var currentSection by rememberSaveable { mutableStateOf(defaultAppSection) }
    var currentDestination by rememberSaveable { mutableStateOf(AppDestination.ROOT) }
    var settingsDestination by rememberSaveable { mutableStateOf(SettingsDestination.ROOT) }
    var profileNavigation by rememberSaveable(stateSaver = ProfileNavigationState.Saver) {
        mutableStateOf(ProfileNavigationState())
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val reminderNavigation by viewModel.reminderProfileNavigation.collectAsStateWithLifecycle()
    val manualDraft by measurementsViewModel.manualWeight.draft.collectAsStateWithLifecycle()
    val measurementsState = if (currentSection == AppSection.MEASUREMENTS) {
        val activeState by measurementsViewModel.uiState.collectAsStateWithLifecycle()
        activeState
    } else {
        MeasurementsUiState()
    }
    val chartsState = if (currentSection == AppSection.CHARTS) {
        val activeState by chartsViewModel.uiState.collectAsStateWithLifecycle()
        activeState
    } else {
        chartsViewModel.initialUiState
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val profiles = buildProfilePresentations(state.accounts, state.pets)
    // A reminder route is an explicit user request and must win the same composition frame in
    // which it arrives. Otherwise the selection reconciliation effect can restore the previously
    // visible profile before the reminder effect gets a chance to apply its destination.
    val requestedProfileKey = reminderWinningProfileKey(
        reminderNavigation = reminderNavigation,
        navigation = profileNavigation,
        selectedMeasurementAccountId = measurementsState.accountSelector.selectedAccountId,
    )
    val profileSelection = if (state.profilesLoaded) {
        reconcileProfileSelection(
            profiles = profiles,
            requestedKey = requestedProfileKey,
            primaryAccountId = state.accountSettings.primaryAccountId,
        )
    } else {
        null
    }
    LaunchedEffect(reminderNavigation?.id, state.profilesLoaded) {
        val request = reminderNavigation ?: return@LaunchedEffect
        if (!state.profilesLoaded) return@LaunchedEffect
        val resolution = resolveReminderProfileNavigation(request, profiles.map { it.key })
        currentSection = AppSection.MEASUREMENTS
        currentDestination = AppDestination.ROOT
        settingsDestination = SettingsDestination.ROOT
        measurementsViewModel.callbacks.onSummaryRequested()
        profileNavigation = if (resolution.profileKey != null) {
            ProfileNavigationState().select(resolution.profileKey)
        } else {
            ProfileNavigationState()
        }
        if (resolution.showUnavailableMessage) {
            snackbarHostState.showSnackbar(resources.getString(R.string.message_profile_no_longer_available))
        }
        viewModel.consumeReminderProfileNavigation(request.id)
    }
    ProfileMeasurementSelectionEffect(
        navigation = profileNavigation,
        selection = profileSelection,
        profilesLoaded = state.profilesLoaded,
        accountSelector = measurementsState.accountSelector,
        onNavigationChanged = { profileNavigation = it },
        onAccountSelected = measurementsViewModel.callbacks.onAccountSelected,
    )
    LaunchedEffect(measurementsViewModel) {
        measurementsViewModel.events.collect { event ->
            when (event) {
                is MeasurementsUiEvent.ShowSnackbar -> snackbarHostState.showSnackbar(event.message.resolve(resources))
                is MeasurementsUiEvent.ManualWeightSaved -> {
                    currentSection = AppSection.MEASUREMENTS
                    currentDestination = AppDestination.ROOT
                    when (val owner = event.owner) {
                        is com.palixander.weightogether.domain.ManualWeightOwner.Human ->
                            profileNavigation = profileNavigation.select(ProfileKey.Human(owner.accountId))
                        is com.palixander.weightogether.domain.ManualWeightOwner.Pet -> {
                            viewModel.petHistoryStateOwner(owner.petId).showSavedMeasurement(event.result)
                            profileNavigation = profileNavigation.select(ProfileKey.Pet(owner.petId))
                        }
                    }
                }
            }
        }
    }
    val selectedPetId = (profileNavigation.destination as? ProfileDestination.PetShell)?.petId
    val petHistoryOwner = selectedPetId?.let { petId ->
        remember(petId) { viewModel.petHistoryStateOwner(petId) }
    }
    LaunchedEffect(manualDraft?.owner, state.accounts, state.pets, state.profilesLoaded) {
        if (state.profilesLoaded) {
            val available = when (val owner = manualDraft?.owner) {
                is com.palixander.weightogether.domain.ManualWeightOwner.Human -> state.accounts.any { it.id == owner.accountId }
                is com.palixander.weightogether.domain.ManualWeightOwner.Pet -> state.pets.any { it.pet.id == owner.petId }
                null -> false
            }
            measurementsViewModel.manualWeight.setOwnerAvailable(available)
        }
    }
    val petHistoryState = petHistoryOwner?.uiState?.collectAsStateWithLifecycle()?.value
    MainUiEventHandler(
        events = viewModel.events,
        snackbarHostState = snackbarHostState,
        onPendingDiscardSnackbarResult = viewModel::onPendingDiscardSnackbarResult,
        onPendingResolutionCompleted = { event ->
            measurementsViewModel.onPendingResolutionCompleted(event.returnDestination)
            if (
                event.returnDestination ==
                PendingResolverReturnDestination.PENDING_QUEUE
            ) {
                currentSection = AppSection.MEASUREMENTS
            }
        },
    )
    ScaleSyncScaffold(
        state = state.copy(
            healthConnectSystemManagementAvailable =
                healthConnectSystemManagementAvailable,
        ),
        currentSection = currentSection,
        currentDestination = currentDestination,
        settingsDestination = settingsDestination,
        profileSelection = profileSelection,
        profileDestination = profileNavigation.destination,
        petHistoryState = petHistoryState,
        manualDraft = manualDraft,
        manualWeightOwner = measurementsViewModel.manualWeight,
        petHistoryCallbacks = petHistoryOwner?.callbacks?.copy(onAddWeightRequested = {
            petHistoryState?.pet?.let { pet ->
                measurementsViewModel.manualWeight.open(com.palixander.weightogether.domain.ManualWeightOwner.Pet(pet.id), pet.displayName)
            }
        }),
        measurementsDestination = measurementsState.destination,
        measurementsCallbacks = measurementsViewModel.callbacks,
        petMeasurementCallbacks = PetMeasurementCallbacks(
            onOpen = viewModel::openPetMeasurement,
            onShowCreate = viewModel::showCreatePet,
            onCreateAndStart = { displayName, species ->
                viewModel.createPetAndStartMeasurement(displayName, species) { pet ->
                    startPetProfileMeasurement(
                        pet = pet,
                        scaleAddress = state.settings.scaleAddress,
                        dismissPetMeasurement = viewModel::cancelPetMeasurement,
                        openManualWeight = { createdPet ->
                            measurementsViewModel.manualWeight.open(
                                com.palixander.weightogether.domain.ManualWeightOwner.Pet(createdPet.id),
                                createdPet.displayName,
                            )
                        },
                        startBleMeasurement = viewModel::startPetMeasurement,
                    )
                }
            },
            onStart = { petId ->
                state.pets.firstOrNull { it.pet.id == petId }?.pet?.let { pet ->
                    startPetProfileMeasurement(
                        pet = pet,
                        scaleAddress = state.settings.scaleAddress,
                        dismissPetMeasurement = viewModel::cancelPetMeasurement,
                        openManualWeight = { selectedPet ->
                            measurementsViewModel.manualWeight.open(
                                com.palixander.weightogether.domain.ManualWeightOwner.Pet(selectedPet.id),
                                selectedPet.displayName,
                            )
                        },
                        startBleMeasurement = viewModel::startPetMeasurement,
                    )
                }
            },
            onCancel = viewModel::cancelPetMeasurement,
            onDone = viewModel::completePetMeasurement,
            onRetry = viewModel::retryPetMeasurement,
        ),
        snackbarHostState = snackbarHostState,
        onSectionSelected = {
            currentSection = it
            currentDestination = AppDestination.ROOT
        },
        onDestinationChanged = { currentDestination = it },
        onSettingsDestinationChanged = { settingsDestination = it },
        onProfileSelected = { key ->
            profileNavigation = profileNavigation.select(key)
            if (key is ProfileKey.Human) measurementsViewModel.callbacks.onAccountSelected(key.accountId)
        },
        onPetBack = { profileNavigation = profileNavigation.back() },
        onRefreshFromScale = viewModel::refreshFromScale,
        onToggleExternalSyncPause = viewModel::toggleExternalSyncPause,
        onCloseProfile = {},
        onSaveProfile = {},
        onProfileHeightChanged = {},
        onProfileBirthDateChanged = {},
        onProfileSexChanged = {},
        settingsCallbacks = SettingsCallbacks(
            onOpenChangelog = { currentDestination = AppDestination.CHANGELOG },
            onHealthConnectAuthorization = requestHealthConnectPermissions,
            onHealthConnectAccessManagement = openHealthConnectAccessManagement,
            onManualScan = viewModel::toggleManualScan,
            onReliabilityMode = viewModel::setReliabilityMode,
            openBatterySettings = openBatterySettings,
            openApplicationSettings = openApplicationSettings,
            onExportBackup = createBackup,
            onImportBackup = openBackup,
            onConfirmBackupImport = viewModel::requestBackupImport,
            onDismissBackupImport = viewModel::dismissBackupPreview,
            accountManagement = AccountManagementCallbacks(
                onAction = viewModel::onAccountManagementAction,
                onCreate = viewModel::createAccount,
                onUpdate = viewModel::updateAccount,
                onUpdateAndContinue = viewModel::updateAccountAndContinue,
                onConfirmProfileUpdate = viewModel::confirmProfileUpdate,
                onSetPrimary = viewModel::setPrimaryAccount,
                onDelete = viewModel::deleteAccount,
                onDeletePrimary = viewModel::deletePrimaryAccount,
            ),
            onWeightDeltaStateChanged = viewModel::updateWeightDeltaEditor,
            onWeightDeltaSave = viewModel::saveWeightDelta,
            onIgnoreUnknownMeasurementsChanged = viewModel::setIgnoreUnknownMeasurements,
            onCreatePet = viewModel::showCreatePetManagement,
            onEditPet = viewModel::showEditPetManagement,
            onPetProfileAction = viewModel::onPetProfileAction,
            onSavePet = { viewModel.savePetManagement() },
            onSavePetAndContinue = { viewModel.savePetManagement(keepEditorOpen = true) },
            onRequestDeletePet = viewModel::requestDeletePet,
            onConfirmDeletePet = viewModel::confirmDeletePet,
            onDismissPetManagement = viewModel::dismissPetManagement,
            onDisableHealthConnect = viewModel::disableHealthConnect,
            onForgetScale = viewModel::forgetScale,
        ),
        resolverCallbacks = MeasurementResolverCallbacks(
            onAccountSelected = viewModel::choosePendingAccount,
            onCreateAccount = { pendingId ->
                viewModel.startCreateAccountForPending(pendingId)
                currentSection = AppSection.SETTINGS
            },
            onShowWithoutSaving = viewModel::showPendingWithoutSaving,
            onIgnoreUnknownMeasurementsChanged =
                viewModel::updateResolverIgnoreUnknownMeasurements,
            onDelete = viewModel::deletePendingFromResolver,
            onLater = viewModel::resolveLater,
        ),
        unsavedPreviewCallbacks = UnsavedPreviewCallbacks(
            onStateChange = viewModel::updateUnsavedPreview,
            onCalculate = viewModel::calculateUnsavedPreview,
            onCloseAndDiscard = viewModel::closeUnsavedPreviewAndDiscard,
        ),
        onOpenResolver = viewModel::openResolver,
        measurementsContent = { padding, summaryHeader ->
            MeasurementsScreen(
                state = measurementsState.copy(
                    isLoading = measurementsState.isLoading || !state.profilesLoaded,
                ),
                callbacks = measurementsViewModel.callbacks.copy(
                    onPendingAssignRequested = viewModel::openResolverFromQueue,
                    onPendingPreviewRequested = viewModel::showPendingWithoutSavingFromQueue,
                    onPendingDeleteRequested = viewModel::deletePendingFromQueue,
                ),
                showAccountSelector = false,
                summaryHeader = summaryHeader,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
            )
        },
        chartsContent = { padding ->
            ChartsScreen(
                state = chartsState,
                callbacks = chartsViewModel.callbacks,
                showAccountSelector = false,
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        },
    )
}

internal data class ReminderProfileNavigationResolution(
    val profileKey: ProfileKey?,
    val showUnavailableMessage: Boolean,
)

internal fun reminderWinningProfileKey(
    reminderNavigation: ReminderProfileNavigationRequest?,
    navigation: ProfileNavigationState,
    selectedMeasurementAccountId: com.palixander.weightogether.domain.AccountId?,
): ProfileKey? = reminderNavigation?.profileKey
    ?: navigation.selectedKey
    ?: selectedMeasurementAccountId?.let(ProfileKey::Human)

internal fun resolveReminderProfileNavigation(
    request: ReminderProfileNavigationRequest,
    profileKeys: List<ProfileKey>,
): ReminderProfileNavigationResolution {
    val existingKey = request.profileKey?.takeIf(profileKeys::contains)
    return ReminderProfileNavigationResolution(
        profileKey = existingKey,
        showUnavailableMessage = request.ownerUnavailable || existingKey == null,
    )
}

@Composable
internal fun ProfileMeasurementSelectionEffect(
    navigation: ProfileNavigationState,
    selection: ProfileSelectionUiState?,
    profilesLoaded: Boolean,
    accountSelector: AccountSelectorUiState,
    onNavigationChanged: (ProfileNavigationState) -> Unit,
    onAccountSelected: (com.palixander.weightogether.domain.AccountId) -> Unit,
) {
    LaunchedEffect(
        selection?.selectedKey,
        selection?.fallback,
        accountSelector.accounts,
        accountSelector.selectedAccountId,
    ) {
        selection?.let {
            val reconciledNavigation = reconcileProfileNavigation(navigation, it, profilesLoaded)
            onNavigationChanged(reconciledNavigation)
            reconciledNavigation.humanAccountIdForMeasurements()?.let { accountId ->
                if (
                    accountSelector.selectedAccountId != accountId &&
                    accountSelector.accounts.any { account -> account.id == accountId }
                ) {
                    onAccountSelected(accountId)
                }
            }
        }
    }
}

/**
 * State-only shell used by production and Compose tests. Keeping Android integrations in
 * [ScaleSyncApp] lets navigation and profile validation be tested with deterministic fakes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScaleSyncScaffold(
    state: MainUiState,
    currentSection: AppSection,
    currentDestination: AppDestination = AppDestination.ROOT,
    settingsDestination: SettingsDestination = SettingsDestination.ROOT,
    profileSelection: ProfileSelectionUiState? = null,
    profileDestination: ProfileDestination = ProfileDestination.HumanShell,
    petHistoryState: PetHistoryUiState? = null,
    petHistoryCallbacks: PetHistoryCallbacks? = null,
    manualDraft: com.palixander.weightogether.ui.manualweight.ManualWeightDraft? = null,
    manualWeightOwner: com.palixander.weightogether.ui.manualweight.ManualWeightStateOwner? = null,
    measurementsDestination: MeasurementsDestination,
    measurementsCallbacks: MeasurementsCallbacks,
    petMeasurementCallbacks: PetMeasurementCallbacks = PetMeasurementCallbacks.None,
    snackbarHostState: SnackbarHostState,
    onSectionSelected: (AppSection) -> Unit,
    onDestinationChanged: (AppDestination) -> Unit = {},
    onSettingsDestinationChanged: (SettingsDestination) -> Unit = {},
    onProfileSelected: (ProfileKey) -> Unit = {},
    onPetBack: () -> Unit = {},
    onCloseProfile: () -> Unit,
    onSaveProfile: () -> Unit,
    onProfileHeightChanged: (String) -> Unit,
    onProfileBirthDateChanged: (String) -> Unit,
    onProfileSexChanged: (Sex) -> Unit,
    settingsCallbacks: SettingsCallbacks,
    onRefreshFromScale: () -> Unit = {},
    onToggleExternalSyncPause: () -> Unit = {},
    resolverCallbacks: MeasurementResolverCallbacks = MeasurementResolverCallbacks.None,
    unsavedPreviewCallbacks: UnsavedPreviewCallbacks = UnsavedPreviewCallbacks.None,
    onOpenResolver: () -> Unit = {},
    measurementsContent: @Composable (PaddingValues, @Composable () -> Unit) -> Unit,
    chartsContent: @Composable (PaddingValues) -> Unit,
) {
    val petDestination = profileDestination as? ProfileDestination.PetShell
    val petProfile = petDestination?.let { destination ->
        state.pets.firstOrNull { it.pet.id == destination.petId }
    }
    val profileEditorOpen = state.profileEditor.isOpen
    val accountEditorOpen = currentSection == AppSection.SETTINGS &&
        settingsDestination == SettingsDestination.PROFILES &&
        state.accountManagement.editor != null && !profileEditorOpen &&
        currentDestination != AppDestination.CHANGELOG
    val changelogOpen = !profileEditorOpen && currentDestination == AppDestination.CHANGELOG
    val settingsDetailOpen = currentSection == AppSection.SETTINGS &&
        settingsDestination != SettingsDestination.ROOT && !changelogOpen
    val settingsBackFocusRequester = remember { FocusRequester() }
    LaunchedEffect(settingsDetailOpen, settingsDestination, accountEditorOpen) {
        if (settingsDetailOpen && !accountEditorOpen) settingsBackFocusRequester.requestFocus()
    }
    val measurementsChrome = measurementsChromeFor(measurementsDestination)
    val showTopBar = when {
        manualDraft != null || accountEditorOpen -> false
        profileEditorOpen -> true
        currentSection == AppSection.MEASUREMENTS -> measurementsChrome.showTopBar
        else -> true
    }
    val showBottomNavigation = manualDraft == null && petDestination == null &&
        !profileEditorOpen && !accountEditorOpen && !changelogOpen && !settingsDetailOpen && when (currentSection) {
        AppSection.MEASUREMENTS -> measurementsChrome.showBottomNavigation
        AppSection.CHARTS, AppSection.SETTINGS -> true
    }
    val contentUsesFullSafeDrawingInsets = shellContentUsesFullSafeDrawingInsets(
        manualDraftOpen = manualDraft != null,
        petProfileOpen = petDestination != null,
        profileEditorOpen = profileEditorOpen,
        currentSection = currentSection,
        measurementsChrome = measurementsChrome,
    )
    val contentWindowInsets = if (contentUsesFullSafeDrawingInsets) {
        WindowInsets.safeDrawing
    } else {
        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
    }

    BackHandler(
        enabled = changelogOpen,
        onBack = { onDestinationChanged(AppDestination.ROOT) },
    )
    BackHandler(
        enabled = settingsDetailOpen && !accountEditorOpen,
        onBack = { onSettingsDestinationChanged(SettingsDestination.ROOT) },
    )
    BackHandler(enabled = petDestination != null, onBack = onPetBack)
    BackHandler(
        enabled = !profileEditorOpen &&
            currentSection == AppSection.MEASUREMENTS &&
            measurementsDestination != MeasurementsDestination.SUMMARY,
        onBack = measurementsCallbacks.onBackRequested,
    )
    BackHandler(enabled = profileEditorOpen, onBack = onCloseProfile)
    BackHandler(enabled = manualDraft != null, onBack = { manualWeightOwner?.dismiss() })

    ScaleSyncTheme {
        Box(Modifier.fillMaxSize()) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.onBackground,
                contentWindowInsets = contentWindowInsets,
                topBar = {
                    if (showTopBar) {
                        ScaleSyncTopBar(
                            title = when {
                                profileEditorOpen -> stringResource(R.string.title_profile)
                                changelogOpen -> stringResource(R.string.title_changelog)
                                settingsDetailOpen -> stringResource(settingsDestination.titleRes)
                                petDestination != null -> petHistoryState?.pet?.displayName
                                    ?: petProfile?.pet?.displayName
                                    ?: stringResource(R.string.title_pet)
                                else -> stringResource(currentSection.titleRes)
                            },
                            showBack = profileEditorOpen || changelogOpen || petDestination != null || settingsDetailOpen,
                            onBack = if (petDestination != null) {
                                onPetBack
                            } else if (changelogOpen) {
                                { onDestinationChanged(AppDestination.ROOT) }
                            } else if (settingsDetailOpen) {
                                { onSettingsDestinationChanged(SettingsDestination.ROOT) }
                            } else {
                                onCloseProfile
                            },
                            backContentDescription = mainBackContentDescription(
                                changelogOpen = changelogOpen,
                                petProfileOpen = petDestination != null,
                                settingsDetailOpen = settingsDetailOpen,
                            ).resolve(LocalContext.current.resources),
                            backModifier = if (settingsDetailOpen) {
                                Modifier
                                    .testTag(MainScreenTestTags.SettingsBack)
                                    .focusRequester(settingsBackFocusRequester)
                            } else {
                                Modifier
                            },
                            showMeasurementActions = petDestination == null && !profileEditorOpen &&
                                currentSection == AppSection.MEASUREMENTS &&
                                measurementsDestination == MeasurementsDestination.SUMMARY,
                            pendingCount = state.resolverQueue.pendingCount,
                            onPendingQueueRequested =
                                measurementsCallbacks.onPendingQueueRequested,
                            onPetMeasurementRequested = petMeasurementCallbacks.onOpen,
                            profileSelection = profileSelection,
                            onProfileSelected = onProfileSelected,
                            isExternalSyncPaused = state.isExternalSyncPaused,
                            onToggleExternalSyncPause = onToggleExternalSyncPause,
                        )
                    }
                },
                bottomBar = {
                    when {
                        profileEditorOpen -> ProfileEditorSaveBar(
                            onSave = onSaveProfile,
                        )
                        showBottomNavigation -> ScaleSyncBottomNavigation(
                            selectedSection = currentSection,
                            onSectionSelected = onSectionSelected,
                        )
                    }
                },
                snackbarHost = {
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.testTag(MainScreenTestTags.SnackbarHost),
                    )
                },
            ) { padding ->
                when {
                    manualDraft != null && manualWeightOwner != null -> com.palixander.weightogether.ui.manualweight.ManualWeightScreen(
                        draft = manualDraft,
                        onWeightChanged = manualWeightOwner::changeWeight,
                        onCommentChanged = manualWeightOwner::changeComment,
                        onDateChanged = manualWeightOwner::changeDate,
                        onTimeChanged = manualWeightOwner::changeTime,
                        onSave = { manualWeightOwner.submit() },
                        onConfirmDuplicate = { manualWeightOwner.submit(true) },
                        onDismissDuplicate = manualWeightOwner::dismissDuplicate,
                        onBack = manualWeightOwner::dismiss,
                        modifier = Modifier.padding(padding).consumeWindowInsets(padding),
                    )
                    petDestination != null -> PetProfileScreen(
                        state = petHistoryState ?: PetHistoryUiState.initial(petDestination.petId),
                        callbacks = petHistoryCallbacks ?: PetHistoryCallbacks({}, { _, _ -> }),
                        contentPadding = padding,
                        onStartMeasurement = { petMeasurementCallbacks.onStart(petDestination.petId) },
                        onEditPet = settingsCallbacks.onEditPet,
                    )

                    profileEditorOpen -> ProfileEditorScreen(
                        state = state.profileEditor,
                        onHeightChanged = onProfileHeightChanged,
                        onBirthDateChanged = onProfileBirthDateChanged,
                        onSexChanged = onProfileSexChanged,
                        contentPadding = padding,
                    )

                    changelogOpen -> ChangelogScreen(contentPadding = padding)

                    currentSection == AppSection.SETTINGS -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .consumeWindowInsets(padding),
                    ) {
                        SettingsScreen(
                            state = state,
                            callbacks = settingsCallbacks,
                            contentPadding = PaddingValues(),
                            destination = settingsDestination,
                            onDestinationChanged = onSettingsDestinationChanged,
                        )
                    }

                    currentSection == AppSection.MEASUREMENTS &&
                        measurementsDestination == MeasurementsDestination.SUMMARY -> {
                        val pullToRefreshState = rememberPullToRefreshState()
                        PullToRefreshBox(
                            isRefreshing = state.isRefreshing,
                            onRefresh = onRefreshFromScale,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag(MainScreenTestTags.PullToRefresh),
                            state = pullToRefreshState,
                            indicator = {
                                PullToRefreshDefaults.Indicator(
                                    state = pullToRefreshState,
                                    isRefreshing = state.isRefreshing,
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .padding(top = padding.calculateTopPadding())
                                        .testTag(MainScreenTestTags.PullToRefreshIndicator),
                                )
                            },
                        ) {
                            measurementsContent(padding) {
                                if (state.profilesLoaded) {
                                    Column {
                                        profileSelection?.let { selection ->
                                            profileFallbackMessageRes(selection)?.let { message ->
                                                Text(
                                                    text = stringResource(message),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.testTag(ProfileSelectorTestTags.Fallback),
                                                )
                                            }
                                        }
                                        HomePetShortcuts(
                                            pets = profileSelection?.profiles
                                                ?.filterIsInstance<ProfilePresentation.Pet>().orEmpty(),
                                            onProfileSelected = onProfileSelected,
                                            onAddPet = settingsCallbacks.onCreatePet,
                                        )
                                    }
                                } else {
                                    androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }

                    currentSection == AppSection.MEASUREMENTS -> measurementsContent(padding) {}

                    else -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .consumeWindowInsets(padding),
                    ) {
                        profileSelection?.let { selection ->
                            ProfileSelector(
                                state = selection.copy(
                                    profiles = selection.profiles.filterIsInstance<ProfilePresentation.Human>(),
                                ),
                                onProfileSelected = onProfileSelected,
                                modifier = Modifier.padding(
                                    horizontal = ScaleSyncDimensions.ContentPadding,
                                    vertical = ScaleSyncDimensions.CompactContentPadding,
                                ),
                            )
                        }
                        Box(Modifier.weight(1f)) { chartsContent(PaddingValues()) }
                    }
                }
            }
            PendingResolverForegroundFallback(
                state = state.resolverQueue,
                onOpen = onOpenResolver,
                modifier = Modifier
                    .padding(horizontal = ScaleSyncDimensions.ContentPadding)
                    .padding(top = ScaleSyncDimensions.ContentPadding),
            )
            state.resolver?.let { resolver ->
                MeasurementResolverDialog(
                    state = resolver,
                    callbacks = resolverCallbacks,
                )
            }
            state.unsavedPreview?.let { preview ->
                UnsavedMeasurementPreviewDialog(
                    state = preview,
                    callbacks = unsavedPreviewCallbacks,
                    snackbarHostState = snackbarHostState,
                )
            }
            PetMeasurementDialog(
                state = state.petMeasurement,
                pets = state.pets,
                callbacks = petMeasurementCallbacks,
            )
            state.petManagement.editor?.let { editor ->
                PetProfileEditorDialog(
                    state = editor,
                    fieldErrors = state.petManagement.fieldErrors,
                    repositoryError = state.petManagement.error,
                    busy = state.petManagement.busy,
                    onAction = settingsCallbacks.onPetProfileAction,
                    onSave = settingsCallbacks.onSavePet,
                    onSaveAndContinue = settingsCallbacks.onSavePetAndContinue,
                    onDismiss = settingsCallbacks.onDismissPetManagement,
                )
            }
            ScaleSyncSystemBarBackgrounds()
        }
    }
}

internal fun mainBackContentDescription(
    changelogOpen: Boolean,
    petProfileOpen: Boolean,
    settingsDetailOpen: Boolean = false,
): UiText = when {
    changelogOpen -> UiText.Resource(R.string.action_back_to_settings)
    settingsDetailOpen -> UiText.Resource(R.string.action_back_to_settings)
    petProfileOpen -> UiText.Resource(R.string.action_back_to_profiles)
    else -> UiText.Resource(R.string.action_close_profile_editor)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScaleSyncTopBar(
    title: String,
    showBack: Boolean,
    onBack: () -> Unit,
    backContentDescription: String,
    backModifier: Modifier,
    showMeasurementActions: Boolean,
    pendingCount: Int,
    onPendingQueueRequested: () -> Unit,
    onPetMeasurementRequested: () -> Unit,
    profileSelection: ProfileSelectionUiState?,
    onProfileSelected: (ProfileKey) -> Unit,
    isExternalSyncPaused: Boolean,
    onToggleExternalSyncPause: () -> Unit,
) {
    if (showMeasurementActions) {
        val externalSyncStateDescription = if (isExternalSyncPaused) {
            stringResource(R.string.state_paused)
        } else {
            stringResource(R.string.state_enabled)
        }
        SummaryTopBar(
            profileSelection = profileSelection,
            onProfileSelected = onProfileSelected,
        ) {
            ScaleSyncIconButton(
                icon = if (isExternalSyncPaused) ScaleSyncIcons.Play else ScaleSyncIcons.Pause,
                contentDescription = if (isExternalSyncPaused) {
                    stringResource(R.string.action_resume_external_sync)
                } else {
                    stringResource(R.string.action_pause_external_sync)
                },
                onClick = onToggleExternalSyncPause,
                modifier = Modifier
                    .testTag(MainScreenTestTags.ExternalSyncAction)
                    .semantics {
                        externalSyncPaused = isExternalSyncPaused
                        stateDescription = externalSyncStateDescription
                    },
                colors = if (isExternalSyncPaused) {
                    IconButtonDefaults.iconButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    )
                } else {
                    IconButtonDefaults.iconButtonColors()
                },
            )
            ScaleSyncIconButton(
                icon = ScaleSyncIcons.Cat,
                contentDescription = stringResource(R.string.action_weigh_pet),
                onClick = onPetMeasurementRequested,
                modifier = Modifier.testTag(MainScreenTestTags.PetMeasurementAction),
            )
            PendingQueueAction(pendingCount, onPendingQueueRequested)
        }
        return
    }
    TopAppBar(
        modifier = Modifier.testTag(MainScreenTestTags.TopBar),
        title = {
            Text(
                text = title,
                modifier = Modifier.testTag(MainScreenTestTags.TopBarTitle),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        navigationIcon = {
            if (showBack) {
                ScaleSyncIconButton(
                    icon = ScaleSyncIcons.Back,
                    contentDescription = backContentDescription,
                    onClick = onBack,
                    modifier = backModifier,
                )
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            titleContentColor = MaterialTheme.colorScheme.onBackground,
        ),
    )
}

@Composable
private fun PendingQueueAction(
    pendingCount: Int,
    onClick: () -> Unit,
) {
    Box {
        ScaleSyncIconButton(
            icon = ScaleSyncIcons.Pending,
            contentDescription = if (pendingCount == 0) {
                stringResource(R.string.pending_queue_empty_description)
            } else {
                pluralStringResource(R.plurals.pending_queue_count_description, pendingCount, pendingCount)
            },
            onClick = onClick,
            modifier = Modifier.testTag(MainScreenTestTags.PendingQueueAction),
        )
        if (pendingCount > 0) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 6.dp, end = 6.dp)
                    .testTag(MainScreenTestTags.PendingQueueBadge)
                    .clearAndSetSemantics { },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            ) {
                Box(modifier = Modifier.padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (pendingCount > 99) "99+" else pendingCount.toString(),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun ScaleSyncBottomNavigation(
    selectedSection: AppSection,
    onSectionSelected: (AppSection) -> Unit,
) {
    NavigationBar(
        modifier = Modifier.testTag(MainScreenTestTags.BottomNavigation),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        tonalElevation = 0.dp,
    ) {
        AppSection.entries.forEach { section ->
            NavigationBarItem(
                selected = selectedSection == section,
                onClick = { onSectionSelected(section) },
                modifier = Modifier.heightIn(min = ScaleSyncDimensions.BottomNavigationItemHeight),
                icon = {
                    Icon(
                        imageVector = section.icon,
                        contentDescription = stringResource(section.titleRes),
                    )
                },
                label = { Text(stringResource(section.titleRes)) },
            )
        }
    }
}
