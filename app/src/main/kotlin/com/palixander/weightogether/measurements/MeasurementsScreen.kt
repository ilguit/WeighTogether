package com.palixander.weightogether.measurements

import com.palixander.weightogether.ui.components.ManualOriginIndicator
import com.palixander.weightogether.ui.components.HistoryMeasurementIndicators
import com.palixander.weightogether.domain.MEASUREMENT_COMMENT_MAX_LENGTH
import com.palixander.weightogether.domain.isValidMeasurementComment
import com.palixander.weightogether.domain.normalizeMeasurementComment

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import com.palixander.weightogether.R
import com.palixander.weightogether.core.BodyMetric
import com.palixander.weightogether.domain.PendingMeasurementId
import com.palixander.weightogether.ui.components.ScaleSyncIconButton
import com.palixander.weightogether.ui.currentAppLocale
import com.palixander.weightogether.ui.components.ScaleSyncRowIcon
import com.palixander.weightogether.ui.components.ScaleSyncSectionTitle
import com.palixander.weightogether.ui.components.ScaleSyncStatusAction
import com.palixander.weightogether.ui.components.ScaleSyncStatusTone
import com.palixander.weightogether.ui.components.ScaleSyncSurface
import com.palixander.weightogether.ui.icons.ScaleSyncIcons
import com.palixander.weightogether.ui.accounts.AccountSelector
import com.palixander.weightogether.ui.theme.ScaleSyncColors
import com.palixander.weightogether.ui.theme.ScaleSyncDimensions
import com.palixander.weightogether.ui.theme.ReferencePalette
import com.palixander.weightogether.ui.theme.ReferenceTone
import com.palixander.weightogether.ui.text.resolve
import com.palixander.weightogether.ui.text.UiText
import com.palixander.weightogether.ui.reference.ExpandedMetricReference
import com.palixander.weightogether.ui.reference.MetricHelpDialog
import com.palixander.weightogether.ui.reference.ReferenceGroupPresentation
import com.palixander.weightogether.ui.reference.ReferenceComponentTestTags
import com.palixander.weightogether.ui.reference.ReferenceMetricGroup
import com.palixander.weightogether.ui.reference.ReferenceMetricPresentation
import com.palixander.weightogether.ui.reference.referenceGroupColumnCount
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val EditorWarning =
    "The change will be saved in history. Available sync destinations will be queued."
private const val MissingMeasurementValue = "—"

private val historyAdditionalFields = MeasurementField.entries.filterNot { field ->
    field in setOf(
        MeasurementField.WEIGHT_KG,
        MeasurementField.BODY_FAT_PERCENT,
        MeasurementField.MUSCLE_MASS_KG,
        MeasurementField.BMI,
    )
}

@Composable
fun MeasurementsScreen(
    state: MeasurementsUiState,
    callbacks: MeasurementsCallbacks,
    modifier: Modifier = Modifier,
    showAccountSelector: Boolean = true,
    summaryHeader: @Composable () -> Unit = {},
) {
    var summaryMetricsExpanded by rememberSaveable { mutableStateOf(false) }
    var expandedHistoryIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var syncMeasurementId by rememberSaveable { mutableStateOf<String?>(null) }
    var helpMeasurementKey by rememberSaveable { mutableStateOf<String?>(null) }
    var helpMetricName by rememberSaveable { mutableStateOf<String?>(null) }
    var helpAccountId by rememberSaveable { mutableStateOf<String?>(null) }
    var helpDestinationName by rememberSaveable { mutableStateOf<String?>(null) }
    var restoreFocusKey by rememberSaveable { mutableStateOf<String?>(null) }
    val helpFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    val referenceSnackbarHostState = remember { SnackbarHostState() }
    val syncItem = state.measurements.firstOrNull {
        it.finalMeasurementId == syncMeasurementId && it.hasSyncPresentation
    }
    val helpItem = state.measurements.firstOrNull { it.presentationKey == helpMeasurementKey }
    val helpMetric = helpItem?.referenceMetrics?.firstOrNull {
        it.definition.metric.name == helpMetricName
    }
    fun helpKey(item: MeasurementUiItem, metric: ReferenceMetricPresentation): String =
        "${item.presentationKey}:${metric.definition.metric.name}"
    val onReferenceInfoClick: (MeasurementUiItem, ReferenceMetricPresentation) -> Unit = { item, metric ->
        helpMeasurementKey = item.presentationKey
        helpMetricName = metric.definition.metric.name
        helpAccountId = state.accountSelector.selectedAccountId?.value
        helpDestinationName = state.destination.name
    }

    LaunchedEffect(helpMetric, state.destination, state.accountSelector.selectedAccountId) {
        if (helpMeasurementKey != null && (
            helpMetric == null || helpDestinationName != state.destination.name ||
            helpAccountId != state.accountSelector.selectedAccountId?.value
        )) {
            helpMeasurementKey = null
            helpMetricName = null
            helpAccountId = null
            helpDestinationName = null
        }
    }
    LaunchedEffect(restoreFocusKey) {
        val key = restoreFocusKey ?: return@LaunchedEffect
        runCatching { helpFocusRequesters[key]?.requestFocus() }
        restoreFocusKey = null
    }

    Column(modifier = modifier.fillMaxSize()) {
        if (
            showAccountSelector && (state.destination == MeasurementsDestination.SUMMARY ||
            state.destination == MeasurementsDestination.HISTORY
            )
        ) {
            AccountSelector(
                state = state.accountSelector,
                onAccountSelected = callbacks.onAccountSelected,
                modifier = Modifier.padding(
                    horizontal = ScaleSyncDimensions.ContentPadding,
                    vertical = ScaleSyncDimensions.CompactContentPadding,
                ),
            )
        }
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            when (state.destination) {
                MeasurementsDestination.SUMMARY -> MeasurementSummaryScreen(
                    summaryHeader = summaryHeader,
                    state = state,
                    metricsExpanded = summaryMetricsExpanded,
                    onMetricsExpandedChange = { summaryMetricsExpanded = it },
                    onSyncRequested = { syncMeasurementId = it.finalMeasurementId },
                    callbacks = callbacks,
                    onReferenceInfoClick = onReferenceInfoClick,
                    helpFocusRequesters = helpFocusRequesters,
                )

                MeasurementsDestination.PENDING_QUEUE -> PendingQueueDestination(
                    pendingMeasurements = state.pendingMeasurements,
                    isClearInProgress = state.pendingClearConfirmation?.isClearing == true,
                    onAssign = callbacks.onPendingAssignRequested,
                    onPreview = callbacks.onPendingPreviewRequested,
                    onDelete = callbacks.onPendingDeleteRequested,
                    onClear = callbacks.onPendingClearRequested,
                    onBack = callbacks.onBackRequested,
                )

                MeasurementsDestination.HISTORY -> MeasurementHistoryScreen(
                    state = state,
                    expandedIds = expandedHistoryIds,
                    onExpandedChange = { id, expanded ->
                        expandedHistoryIds = if (expanded) {
                            (expandedHistoryIds + id).distinct()
                        } else {
                            expandedHistoryIds - id
                        }
                    },
                    onSyncRequested = { syncMeasurementId = it.finalMeasurementId },
                    callbacks = callbacks,
                    onReferenceInfoClick = onReferenceInfoClick,
                    helpFocusRequesters = helpFocusRequesters,
                )

                MeasurementsDestination.EDITOR -> state.editor?.let { editor ->
                    MeasurementEditorScreen(editor = editor, callbacks = callbacks)
                } ?: MissingEditorState(onBack = callbacks.onBackRequested)
            }

            state.deleteConfirmation?.let { confirmation ->
                DeleteMeasurementDialog(
                    confirmation = confirmation,
                    onConfirm = { callbacks.onDeleteConfirmed(confirmation.measurementId) },
                    onDismiss = callbacks.onDeleteDismissed,
                )
            }
            state.pendingClearConfirmation?.let { confirmation ->
                ClearPendingDialog(
                    confirmation = confirmation,
                    onConfirm = callbacks.onPendingClearConfirmed,
                    onDismiss = callbacks.onPendingClearDismissed,
                )
            }
            SnackbarHost(
                hostState = referenceSnackbarHostState,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    syncItem?.let { item ->
        MeasurementSyncSheet(
            item = item,
            onRetry = {
                callbacks.onRetryRequested(item.id)
                syncMeasurementId = null
            },
            onDismiss = { syncMeasurementId = null },
        )
    }

    if (helpItem != null && helpMetric != null) {
        MetricHelpDialog(
            presentation = helpMetric,
            snackbarHostState = referenceSnackbarHostState,
            onDismissRequest = {
                restoreFocusKey = helpKey(helpItem, helpMetric)
                helpMeasurementKey = null
                helpMetricName = null
                helpAccountId = null
                helpDestinationName = null
            },
            manualWarning = helpItem.isManuallyEdited,
            legacyHeightWarning = helpItem.hasRestoredRatingHeight,
            usedDataText = referenceUsedDataText(helpItem),
        )
    }
}

@Composable
private fun PendingQueueDestination(
    pendingMeasurements: List<PendingMeasurementUiItem>,
    isClearInProgress: Boolean,
    onAssign: (PendingMeasurementId) -> Unit,
    onPreview: (PendingMeasurementId) -> Unit,
    onDelete: (PendingMeasurementId) -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .widthIn(max = 680.dp)
            .fillMaxHeight()
            .fillMaxWidth()
            .testTag("pending-queue"),
        contentPadding = PaddingValues(
            horizontal = ScaleSyncDimensions.ContentPadding,
            vertical = ScaleSyncDimensions.CompactContentPadding,
        ),
        verticalArrangement = Arrangement.spacedBy(ScaleSyncDimensions.ItemSpacing),
    ) {
        item {
            NestedScreenHeader(
                title = stringResource(R.string.measurement_unassigned),
                backContentDescription = stringResource(R.string.measurement_back_to_latest),
                onBack = onBack,
            )
        }
        if (pendingMeasurements.isEmpty()) {
            item { EmptyPendingQueueCard() }
        } else {
            item {
                OutlinedButton(
                    onClick = onClear,
                    enabled = !isClearInProgress,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = ScaleSyncDimensions.TouchTarget)
                        .testTag("pending-clear-all"),
                ) {
                    Text(stringResource(R.string.action_clear_all))
                }
            }
            items(
                items = pendingMeasurements,
                key = { it.id.value },
            ) { pending ->
                PendingMeasurementCard(
                    pending = pending,
                    onAssign = { onAssign(pending.id) },
                    onPreview = { onPreview(pending.id) },
                    onDelete = { onDelete(pending.id) },
                )
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun ClearPendingDialog(
    confirmation: PendingClearConfirmation,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        modifier = Modifier.testTag("pending-clear-dialog"),
        onDismissRequest = { if (!confirmation.isClearing) onDismiss() },
        icon = { Icon(ScaleSyncIcons.Delete, contentDescription = null) },
        title = { Text(stringResource(R.string.measurement_clear_pending_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    pluralStringResource(
                        R.plurals.measurement_clear_pending_message,
                        confirmation.count,
                        confirmation.count,
                    ),
                )
                confirmation.errorMessage?.let { error ->
                    Text(
                        text = error.resolve(LocalContext.current.resources),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("pending-clear-error"),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !confirmation.isClearing,
                modifier = Modifier
                    .heightIn(min = ScaleSyncDimensions.TouchTarget)
                    .testTag("pending-clear-confirm"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(if (confirmation.isClearing) stringResource(R.string.state_clearing) else stringResource(R.string.action_clear))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !confirmation.isClearing,
                modifier = Modifier.heightIn(min = ScaleSyncDimensions.TouchTarget),
            ) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun PendingMeasurementCard(
    pending: PendingMeasurementUiItem,
    onAssign: () -> Unit,
    onPreview: () -> Unit,
    onDelete: () -> Unit,
) {
    ScaleSyncSurface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pending-card-${pending.id.value}"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = localizedMeasurementDateTime(pending.measuredAt),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                PendingMeasurementValue(
                    label = stringResource(R.string.metric_weight),
                    value = stringResource(R.string.measurement_value_with_unit, formatDisplayValue(MeasurementField.WEIGHT_KG, pending.weightKg, currentAppLocale()), stringResource(R.string.unit_kg)),
                    modifier = Modifier.weight(1f),
                )
                PendingMeasurementValue(
                    label = stringResource(R.string.metric_impedance),
                    value = pending.impedanceOhm?.let {
                        stringResource(R.string.measurement_value_with_unit, it, stringResource(R.string.unit_ohm_symbol))
                    } ?: MissingMeasurementValue,
                    modifier = Modifier.weight(1f),
                )
            }
            if (pending.isProcessing) {
                ProcessingStatus(
                    modifier = Modifier.testTag("pending-processing-${pending.id.value}"),
                )
            } else {
                Button(
                    onClick = onAssign,
                    enabled = pending.canAssign,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = ScaleSyncDimensions.TouchTarget)
                        .testTag("pending-assign-${pending.id.value}"),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text(stringResource(R.string.action_assign))
                }
                OutlinedButton(
                    onClick = onPreview,
                    enabled = pending.canPreview,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = ScaleSyncDimensions.TouchTarget)
                        .testTag("pending-preview-${pending.id.value}"),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text(stringResource(R.string.action_preview_without_saving))
                }
                TextButton(
                    onClick = onDelete,
                    enabled = pending.canDelete,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = ScaleSyncDimensions.TouchTarget)
                        .testTag("pending-delete-${pending.id.value}"),
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Icon(
                        imageVector = ScaleSyncIcons.Delete,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(stringResource(R.string.action_delete), modifier = Modifier.padding(start = 5.dp))
                }
            }
        }
    }
}

@Composable
private fun ProcessingStatus(modifier: Modifier = Modifier) {
    ScaleSyncSurface(
        modifier = modifier.fillMaxWidth(),
        containerColor = ScaleSyncColors.SurfaceInfo,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = stringResource(R.string.state_processing),
            color = MaterialTheme.colorScheme.secondary,
            fontWeight = FontWeight.Medium,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
private fun PendingMeasurementValue(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium,
        )
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun EmptyPendingQueueCard() {
    ScaleSyncSurface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("empty-pending-queue"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 26.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ScaleSyncSectionTitle(stringResource(R.string.measurement_no_pending))
            Text(
                stringResource(R.string.measurement_all_processed),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun MeasurementSummaryScreen(
    state: MeasurementsUiState,
    metricsExpanded: Boolean,
    onMetricsExpandedChange: (Boolean) -> Unit,
    onSyncRequested: (MeasurementUiItem) -> Unit,
    callbacks: MeasurementsCallbacks,
    onReferenceInfoClick: (MeasurementUiItem, ReferenceMetricPresentation) -> Unit,
    helpFocusRequesters: MutableMap<String, FocusRequester>,
    summaryHeader: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 680.dp).fillMaxSize()
                .testTag("measurement-summary-list"),
            contentPadding = PaddingValues(
                horizontal = ScaleSyncDimensions.ContentPadding,
                vertical = ScaleSyncDimensions.CompactContentPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(ScaleSyncDimensions.ItemSpacing),
        ) {
            item(key = "summary-header") { summaryHeader() }
            when {
                state.isLoading && state.summary == null -> item {
                    LoadingState(stringResource(R.string.measurement_loading_latest))
                }
                state.hasNoLatestMeasurement -> item { NoLatestMeasurementState() }
                state.summary != null -> {
                    if (state.isLoading) {
                        item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    }
                    item {
                        MeasurementSummaryCard(
                            summary = state.summary,
                            expanded = metricsExpanded,
                            onExpandedChange = onMetricsExpandedChange,
                            onHistoryRequested = callbacks.onHistoryRequested,
                            onSyncRequested = { onSyncRequested(state.summary.latest) },
                            onEditRequested = {
                                callbacks.onEditRequested(
                                    state.summary.latest.id,
                                    MeasurementEditorOrigin.SUMMARY,
                                )
                            },
                            onDeleteRequested = {
                                callbacks.onDeleteRequested(state.summary.latest.id)
                            },
                            onReferenceInfoClick = onReferenceInfoClick,
                            helpFocusRequesters = helpFocusRequesters,
                            summaryCommentState = state.summaryCommentState,
                            onSummaryCommentSaveRequested = callbacks.onSummaryCommentSaveRequested,
                        )
                    }
                    state.homeKgChart?.let { homeKgChart ->
                        item {
                            HomeKgChart(
                                state = homeKgChart,
                                onSeriesToggled = callbacks.onHomeKgChartSeriesToggled,
                            )
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun MeasurementSummaryCard(
    summary: MeasurementSummaryPresentation,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSyncRequested: () -> Unit,
    onHistoryRequested: () -> Unit,
    onEditRequested: () -> Unit,
    onDeleteRequested: () -> Unit,
    onReferenceInfoClick: (MeasurementUiItem, ReferenceMetricPresentation) -> Unit,
    helpFocusRequesters: MutableMap<String, FocusRequester>,
    summaryCommentState: SummaryCommentState? = null,
    onSummaryCommentSaveRequested: (String?) -> Unit = {},
) {
    var menuExpanded by rememberSaveable(summary.latest.presentationKey) { mutableStateOf(false) }
    val commentState = summaryCommentState?.takeIf { it.targetMeasurementId != null }
    var commentEditorMode by rememberSaveable(summary.latest.presentationKey) {
        mutableStateOf(SummaryCommentEditorMode.None)
    }
    var commentDraft by rememberSaveable(summary.latest.presentationKey) { mutableStateOf("") }
    val summaryExpansionState = stringResource(
        if (expanded) R.string.state_expanded else R.string.state_collapsed,
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .testTag("measurement-summary"),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        border = BorderStroke(1.dp, ScaleSyncColors.PrimaryContainerDim),
    ) {
        Column(
            Modifier.padding(
                horizontal = 16.dp,
                vertical = ScaleSyncDimensions.CompactContentPadding,
            ),
        ) {
            SummaryHeader(
                date = {
                    Text(
                        text = localizedMeasurementDateTime(summary.latest.measuredAt),
                        modifier = Modifier.testTag("summary-date"),
                        color = ScaleSyncColors.Secondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                },
                history = {
                    TextButton(
                        onClick = onHistoryRequested,
                        modifier = Modifier
                            .heightIn(min = ScaleSyncDimensions.TouchTarget)
                            .testTag("summary-history"),
                        colors = ButtonDefaults.textButtonColors(contentColor = ScaleSyncColors.PrimaryPressed),
                        contentPadding = PaddingValues(0.dp),
                    ) { Text(stringResource(R.string.measurement_history_action)) }
                },
                actions = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (summary.latest.hasSyncPresentation) {
                            SummaryStatusAction(
                                icon = summary.latest.sync.state.icon,
                                contentDescription = summary.latest.sync.label.resolve(LocalContext.current.resources),
                                onClick = onSyncRequested,
                                tone = summary.latest.sync.state.tone,
                                enabled = summary.latest.canSync,
                                modifier = Modifier.testTag("summary-sync-status"),
                            )
                        }
                        commentState?.let { comment ->
                            if (commentEditorMode == SummaryCommentEditorMode.None) {
                                val hasStoredComment = comment.currentComment != null
                                ScaleSyncIconButton(
                                    icon = ScaleSyncIcons.Comment,
                                    contentDescription = stringResource(
                                        if (hasStoredComment) {
                                            R.string.measurement_comment_edit
                                        } else {
                                            R.string.measurement_comment_add
                                        },
                                    ),
                                    onClick = {
                                        commentEditorMode = if (hasStoredComment) {
                                            SummaryCommentEditorMode.Editing
                                        } else {
                                            SummaryCommentEditorMode.Adding
                                        }
                                        commentDraft = if (hasStoredComment) {
                                            comment.currentComment.orEmpty()
                                        } else {
                                            ""
                                        }
                                    },
                                    modifier = Modifier.testTag(
                                        if (hasStoredComment) {
                                            "summary-comment-edit"
                                        } else {
                                            "summary-comment-add"
                                        },
                                    ),
                                )
                            }
                        }
                        if (summary.latest.hasFinalActions) Box {
                            ScaleSyncIconButton(
                                icon = ScaleSyncIcons.More,
                                contentDescription = stringResource(R.string.measurement_latest_actions),
                                onClick = { menuExpanded = true },
                                enabled = summary.latest.canEdit || summary.latest.canDelete,
                                modifier = Modifier.testTag("summary-more-actions"),
                            )
                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                                containerColor = MaterialTheme.colorScheme.surface,
                                shape = MaterialTheme.shapes.medium,
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_edit)) },
                                    leadingIcon = { Icon(ScaleSyncIcons.Edit, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        onEditRequested()
                                    },
                                    enabled = summary.latest.canEdit,
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) },
                                    modifier = Modifier.testTag("summary-delete-measurement"),
                                    leadingIcon = {
                                        Icon(
                                            imageVector = ScaleSyncIcons.Delete,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onDeleteRequested()
                                    },
                                    enabled = summary.latest.canDelete,
                                )
                            }
                        }
                    }
                },
            )

            val referenceMetrics = summary.latest.referenceMetrics.takeUnless {
                summary.latest.isPreliminary
            }.orEmpty()
            val weightReference = referenceMetrics.firstOrNull {
                it.definition.metric == BodyMetric.WEIGHT
            }
            FlowRow(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Column {
                    if (!expanded && weightReference != null) {
                        CompactSummaryReferenceMetric(
                            presentation = weightReference,
                            primary = true,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    } else if (weightReference == null) {
                        FlowRow(
                            modifier = Modifier.padding(top = 4.dp).semantics(mergeDescendants = true) {},
                        ) {
                            Text(
                                text = formatDisplayValue(
                                    MeasurementField.WEIGHT_KG,
                                    summary.latest.values.weightKg,
                                ),
                                fontSize = 32.sp,
                                lineHeight = 36.sp,
                                fontWeight = FontWeight.Medium,
                                letterSpacing = (-1).sp,
                            )
                            Text(
                                text = stringResource(R.string.measurement_prefixed_unit, stringResource(R.string.unit_kg)),
                                modifier = Modifier.align(Alignment.Bottom).padding(bottom = 4.dp),
                                color = ScaleSyncColors.Secondary,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                }
                ManualOriginIndicator(summary.latest.origin, Modifier.testTag("summary-manual-origin"))
            }
            if (summary.latest.isWeightOnly) {
                Text(
                    text = stringResource(R.string.measurement_weight_only),
                    modifier = Modifier.testTag("summary-weight-only-label"),
                    color = MaterialTheme.colorScheme.secondary,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            if (summary.latest.isPreliminary) {
                ProcessingStatus(modifier = Modifier.testTag("summary-processing-status"))
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = if (commentState != null) {
                    Modifier.testTag("summary-comment")
                } else {
                    Modifier
                },
            ) {
                Text(
                    text = formatWeightDelta(summary.weightDeltaKg),
                    color = ScaleSyncColors.Secondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (commentState != null &&
                    commentState.currentComment != null &&
                    commentEditorMode == SummaryCommentEditorMode.None
                ) {
                    Text(
                        text = commentState.currentComment.orEmpty(),
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 8.dp)
                            .testTag("summary-comment-text"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = ScaleSyncColors.Secondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            if (commentState != null && commentEditorMode != SummaryCommentEditorMode.None) {
                SummaryCommentSection(
                    draft = commentDraft,
                    onDraftChange = { commentDraft = it },
                    onSaveRequested = { value ->
                        onSummaryCommentSaveRequested(value)
                        commentEditorMode = SummaryCommentEditorMode.None
                    },
                    onCancelRequested = {
                        commentEditorMode = SummaryCommentEditorMode.None
                        commentDraft = commentState.currentComment.orEmpty()
                    },
                )
            }

            if (!expanded) {
                if (referenceMetrics.isNotEmpty()) {
                    CompactReferenceGrid(
                        metrics = summaryKeyReferenceMetrics(referenceMetrics),
                        modifier = Modifier.padding(top = ScaleSyncDimensions.CompactContentPadding),
                    )
                } else {
                    MetricDetailsGrid(
                        metrics = summary.keyMetrics,
                        modifier = Modifier.padding(top = ScaleSyncDimensions.CompactContentPadding),
                    )
                }
            }

            TextButton(
                onClick = { onExpandedChange(!expanded) },
                colors = ButtonDefaults.textButtonColors(contentColor = ScaleSyncColors.PrimaryPressed),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = ScaleSyncDimensions.TouchTarget)
                    .semantics {
                        stateDescription = summaryExpansionState
                    }
                    .testTag("summary-expand-metrics"),
            ) {
                Text(if (expanded) stringResource(R.string.action_hide_metrics) else stringResource(R.string.action_all_metrics))
                Icon(
                    imageVector = ScaleSyncIcons.ChevronDown,
                    contentDescription = null,
                    modifier = Modifier.padding(start = 6.dp).size(18.dp).rotate(if (expanded) 180f else 0f),
                )
            }

            if (expanded) {
                HorizontalDivider(color = ScaleSyncColors.PrimaryContainerDim)
                if (referenceMetrics.isNotEmpty() && weightReference != null) {
                    Column(
                        modifier = Modifier.padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        MeasurementReferenceMetric(
                            item = summary.latest,
                            metric = weightReference,
                            onInfoClick = onReferenceInfoClick,
                            focusRequesters = helpFocusRequesters,
                        )
                        MeasurementReferenceGroups(
                            item = summary.latest,
                            metrics = referenceMetrics.filterNot {
                                it.definition.metric == BodyMetric.WEIGHT
                            },
                            onInfoClick = onReferenceInfoClick,
                            focusRequesters = helpFocusRequesters,
                        )
                    }
                } else {
                    MetricDetailsGrid(
                        metrics = summary.additionalMetrics,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricDetailsGrid(
    metrics: List<MeasurementMetricPresentation>,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columnCount = if (maxWidth < 300.dp || LocalDensity.current.fontScale > 1.3f) 1 else 2
        Column {
            metrics.chunked(columnCount).forEach { rowMetrics ->
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    rowMetrics.forEach { metric ->
                        MetricDetail(metric = metric, modifier = Modifier.weight(1f))
                    }
                    repeat(columnCount - rowMetrics.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private enum class SummaryCommentEditorMode {
    None,
    Adding,
    Editing,
}

@Composable
private fun SummaryCommentSection(
    draft: String,
    onDraftChange: (String) -> Unit,
    onSaveRequested: (String?) -> Unit,
    onCancelRequested: () -> Unit,
) {
    val normalizedLength = normalizeMeasurementComment(draft).orEmpty().length
    val isCommentTooLong = !isValidMeasurementComment(draft)

    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        OutlinedTextField(
            value = draft,
            onValueChange = onDraftChange,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("summary-comment-input"),
            label = { Text(stringResource(R.string.measurement_comment_label)) },
            supportingText = {
                if (isCommentTooLong) {
                    Text(
                        text = stringResource(R.string.measurement_comment_too_long),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    text = stringResource(
                        R.string.measurement_comment_counter,
                        normalizedLength,
                        MEASUREMENT_COMMENT_MAX_LENGTH,
                    ),
                )
            },
            isError = isCommentTooLong,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(
                onClick = { onSaveRequested(normalizeMeasurementComment(draft)) },
                enabled = !isCommentTooLong,
                modifier = Modifier
                    .heightIn(min = ScaleSyncDimensions.TouchTarget)
                    .testTag("summary-comment-save"),
            ) { Text(stringResource(R.string.action_save)) }
            TextButton(
                onClick = onCancelRequested,
                modifier = Modifier
                    .heightIn(min = ScaleSyncDimensions.TouchTarget)
                    .testTag("summary-comment-cancel"),
            ) { Text(stringResource(R.string.action_cancel)) }
        }
    }
}

@Composable
private fun MetricDetail(
    metric: MeasurementMetricPresentation,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .heightIn(min = ScaleSyncDimensions.TouchTarget)
            .padding(vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = metric.label.resolve(LocalContext.current.resources),
            color = ScaleSyncColors.Secondary,
            style = MaterialTheme.typography.bodySmall,
        )
        Text(text = metric.displayValue(), style = MaterialTheme.typography.titleSmall)
    }
}

private fun summaryKeyReferenceMetrics(
    metrics: List<ReferenceMetricPresentation>,
): List<ReferenceMetricPresentation> {
    val order = listOf(
        BodyMetric.BODY_FAT_PERCENT,
        BodyMetric.MUSCLE_MASS,
        BodyMetric.WATER_PERCENT,
        BodyMetric.BMI,
    )
    val byMetric = metrics.associateBy { it.definition.metric }
    return order.mapNotNull(byMetric::get)
}

@Composable
private fun CompactReferenceGrid(
    metrics: List<ReferenceMetricPresentation>,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columnCount = if (maxWidth >= 300.dp && LocalDensity.current.fontScale <= 1.3f) 2 else 1
        Column(
            modifier = Modifier.testTag(
                if (columnCount == 2) ReferenceComponentTestTags.GridTwoColumns
                else ReferenceComponentTestTags.GridOneColumn,
            ),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            metrics.chunked(columnCount).forEach { rowMetrics ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    rowMetrics.forEach { metric ->
                        CompactSummaryReferenceMetric(metric, modifier = Modifier.weight(1f))
                    }
                    repeat(columnCount - rowMetrics.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun CompactSummaryReferenceMetric(
    presentation: ReferenceMetricPresentation,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
) {
    val referenceContent = ReferencePalette.colors(presentation.tone).content
    Column(
        modifier = modifier
            .clearAndSetSemantics {
                contentDescription = presentation.compactAccessibilityDescription
            }
            .padding(vertical = if (primary) 2.dp else 6.dp)
            .testTag("summary-reference-${presentation.definition.metric.name}"),
        verticalArrangement = Arrangement.spacedBy(if (primary) 0.dp else 2.dp),
    ) {
        if (!primary) {
            Text(
                text = presentation.title,
                color = ScaleSyncColors.Secondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        FlowRow {
            Text(
                text = presentation.visualNumber
                    ?: stringResource(R.string.reference_missing_value_symbol),
                color = referenceContent,
                fontSize = if (primary) 40.sp else MaterialTheme.typography.titleMedium.fontSize,
                lineHeight = if (primary) 44.sp else MaterialTheme.typography.titleMedium.lineHeight,
                fontWeight = if (primary) FontWeight.Medium else FontWeight.Normal,
                letterSpacing = if (primary) (-1).sp else MaterialTheme.typography.titleMedium.letterSpacing,
                modifier = Modifier
                    .semantics {
                        compactSummaryReferenceContentColor = referenceContent.value.toLong()
                    }
                    .testTag("summary-reference-value-${presentation.definition.metric.name}"),
            )
            if (presentation.visualNumber != null) {
                Text(
                    text = stringResource(R.string.measurement_prefixed_unit, presentation.visibleUnit),
                    modifier = Modifier
                        .align(Alignment.Bottom)
                        .then(if (primary) Modifier.padding(bottom = 5.dp) else Modifier)
                        .semantics {
                            compactSummaryReferenceContentColor = referenceContent.value.toLong()
                        }
                        .testTag("summary-reference-unit-${presentation.definition.metric.name}"),
                    color = referenceContent,
                    style = if (primary) {
                        MaterialTheme.typography.bodyLarge
                    } else {
                        MaterialTheme.typography.bodySmall
                    },
                )
            }
        }
    }
}

internal val CompactSummaryReferenceContentColorKey =
    SemanticsPropertyKey<Long>("CompactSummaryReferenceContentColor")

internal var SemanticsPropertyReceiver.compactSummaryReferenceContentColor by
    CompactSummaryReferenceContentColorKey

@Composable
private fun MeasurementReferenceGroups(
    item: MeasurementUiItem,
    metrics: List<ReferenceMetricPresentation>,
    onInfoClick: (MeasurementUiItem, ReferenceMetricPresentation) -> Unit,
    focusRequesters: MutableMap<String, FocusRequester>,
    modifier: Modifier = Modifier,
) {
    val groups = ReferenceMetricGroup.entries.mapNotNull { group ->
        metrics.filter { it.definition.group == group }
            .takeIf(List<ReferenceMetricPresentation>::isNotEmpty)
            ?.let { ReferenceGroupPresentation(group, group.titleRes?.let { stringResource(it) }, it) }
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val width = maxWidth
        val fontScale = LocalDensity.current.fontScale
        val twoColumns = groups.any { group ->
            referenceGroupColumnCount(group.metrics, width, fontScale) == 2
        }
        Column(
            modifier = Modifier.testTag(
                if (twoColumns) ReferenceComponentTestTags.GridTwoColumns
                else ReferenceComponentTestTags.GridOneColumn,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            groups.forEach { group ->
                val columnCount = referenceGroupColumnCount(group.metrics, width, fontScale)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    group.title?.let { title ->
                        Text(
                            title,
                            modifier = Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    group.metrics.chunked(columnCount).forEach { rowMetrics ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            rowMetrics.forEach { metric ->
                                MeasurementReferenceMetric(
                                    item = item,
                                    metric = metric,
                                    onInfoClick = onInfoClick,
                                    focusRequesters = focusRequesters,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(columnCount - rowMetrics.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MeasurementReferenceMetric(
    item: MeasurementUiItem,
    metric: ReferenceMetricPresentation,
    onInfoClick: (MeasurementUiItem, ReferenceMetricPresentation) -> Unit,
    focusRequesters: MutableMap<String, FocusRequester>,
    modifier: Modifier = Modifier,
) {
    val key = "${item.presentationKey}:${metric.definition.metric.name}"
    val focusRequester = remember(key) { FocusRequester() }
    DisposableEffect(key, focusRequester) {
        focusRequesters[key] = focusRequester
        onDispose {
            if (focusRequesters[key] === focusRequester) focusRequesters.remove(key)
        }
    }
    ExpandedMetricReference(
        presentation = metric,
        onInfoClick = { onInfoClick(item, metric) },
        modifier = modifier.testTag(
            "reference-metric-${item.presentationKey}-${metric.definition.metric.name}",
        ),
        infoButtonModifier = Modifier.focusRequester(focusRequester),
    )
}

@Composable
private fun referenceUsedDataText(item: MeasurementUiItem): String? {
    val height = item.ratingHeightCm ?: return null
    val age = item.referenceAge ?: return null
    val locale = LocalConfiguration.current.locales[0]
    val formattedHeight = NumberFormat.getNumberInstance(locale).apply {
        maximumFractionDigits = 2
        minimumFractionDigits = 0
    }.format(height)
    return stringResource(R.string.reference_used_data, formattedHeight, age)
}

@Composable
private fun MeasurementHistoryScreen(
    state: MeasurementsUiState,
    expandedIds: List<String>,
    onExpandedChange: (String, Boolean) -> Unit,
    onSyncRequested: (MeasurementUiItem) -> Unit,
    callbacks: MeasurementsCallbacks,
    onReferenceInfoClick: (MeasurementUiItem, ReferenceMetricPresentation) -> Unit,
    helpFocusRequesters: MutableMap<String, FocusRequester>,
) {
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(state.scrollToMeasurementId, state.measurements, state.isLoading) {
        val index = state.measurements.indexOfFirst { it.id == state.scrollToMeasurementId }
        if (state.scrollToMeasurementId != null && index >= 0 && !state.isLoading) {
            listState.scrollToItem(index + 1)
            callbacks.onScrollToMeasurementHandled()
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .widthIn(max = 680.dp)
            .fillMaxHeight()
            .fillMaxWidth()
            .testTag("measurement-history"),
        contentPadding = PaddingValues(
            horizontal = ScaleSyncDimensions.ContentPadding,
            vertical = ScaleSyncDimensions.CompactContentPadding,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            NestedScreenHeader(
                title = stringResource(R.string.measurement_history),
                onAdd = callbacks.onAddWeightRequested,
                addEnabled = state.accountSelector.selectedAccountId != null,
                backContentDescription = stringResource(R.string.measurement_back_to_latest),
                onBack = callbacks.onBackRequested,
            )
        }
        if (state.isLoading) {
            item {
                val loadingHistoryDescription = stringResource(R.string.a11y_loading_history)
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = loadingHistoryDescription },
                )
            }
        }
        if (state.isHistoryEmpty) {
            item { EmptyHistoryCard() }
        } else {
            items(state.measurements, key = { it.presentationKey }) { item ->
                MeasurementHistoryCard(
                    item = item,
                    expanded = item.presentationKey in expandedIds,
                    onExpandedChange = { onExpandedChange(item.presentationKey, it) },
                    onSyncRequested = { onSyncRequested(item) },
                    callbacks = callbacks,
                    onReferenceInfoClick = onReferenceInfoClick,
                    helpFocusRequesters = helpFocusRequesters,
                )
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }
}

@Composable
internal fun MeasurementHistoryCard(
    item: MeasurementUiItem,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSyncRequested: () -> Unit,
    callbacks: MeasurementsCallbacks,
    onReferenceInfoClick: (MeasurementUiItem, ReferenceMetricPresentation) -> Unit,
    helpFocusRequesters: MutableMap<String, FocusRequester>,
) {
    val toggleLabel = stringResource(if (expanded) R.string.a11y_collapse_measurement else R.string.a11y_expand_measurement)
    val expansionState = stringResource(if (expanded) R.string.state_expanded else R.string.state_collapsed)
    ScaleSyncSurface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .testTag("history-card-${item.id}"),
        contentPadding = PaddingValues(0.dp),
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 72.dp)
                        .clickable(
                            role = Role.Button,
                            onClickLabel = toggleLabel,
                        ) { onExpandedChange(!expanded) }
                        .semantics {
                            stateDescription = expansionState
                        }
                        .testTag("history-toggle-${item.id}")
                        .padding(start = 16.dp, top = 14.dp, bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = localizedMeasurementDateTime(item.measuredAt),
                                modifier = Modifier.testTag("history-header-date-${item.presentationKey}"),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            if (expanded && !item.isWeightOnly) {
                                HistoryMeasurementIndicators(item.origin, item.isManuallyEdited, "history-${item.id}")
                            }
                        }
                        if (!expanded || item.isWeightOnly) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.measurement_value_with_unit, formatDisplayValue(MeasurementField.WEIGHT_KG, item.values.weightKg, currentAppLocale()), stringResource(R.string.unit_kg)),
                                    modifier = Modifier.testTag("history-header-weight-${item.presentationKey}"),
                                    style = MaterialTheme.typography.titleMedium,
                                    softWrap = true,
                                )
                                HistoryMeasurementIndicators(item.origin, item.isManuallyEdited, "history-${item.id}")
                                item.comment?.let { comment ->
                                    Text(
                                        text = comment,
                                        modifier = Modifier.weight(1f).testTag("history-comment-${item.id}"),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.End,
                                    )
                                }
                            }
                        }
                        if (item.isWeightOnly) {
                            Text(
                                text = stringResource(R.string.measurement_weight_only),
                                modifier = Modifier.testTag("history-weight-only-label-${item.id}"),
                                color = MaterialTheme.colorScheme.secondary,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        if (item.isPreliminary) {
                            ProcessingStatus(
                                modifier = Modifier.testTag(
                                    "history-processing-status-${item.presentationKey}",
                                ),
                            )
                        }
                        Text(
                            text = historySubtitle(item),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Icon(
                        imageVector = ScaleSyncIcons.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.rotate(if (expanded) 90f else 0f),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (item.hasSyncPresentation) {
                    ScaleSyncStatusAction(
                        icon = item.sync.state.icon,
                        contentDescription = item.sync.label.resolve(LocalContext.current.resources),
                        onClick = onSyncRequested,
                        tone = item.sync.state.tone,
                        enabled = item.canSync,
                        modifier = Modifier.padding(end = 8.dp).testTag("history-sync-${item.id}"),
                    )
                }
            }

            if (expanded) {
                HorizontalDivider()
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (item.isManuallyEdited) {
                        ScaleSyncSurface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("history-manual-notice-${item.id}"),
                            containerColor = ScaleSyncColors.SurfaceInfo,
                            contentPadding = PaddingValues(14.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    MANUALLY_EDITED_HISTORY_MESSAGE,
                                    modifier = Modifier.weight(1f),
                                    color = MaterialTheme.colorScheme.secondary,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                    if (!item.isWeightOnly && !item.isManuallyEdited &&
                        item.origin == com.palixander.weightogether.domain.MeasurementOrigin.MANUAL
                    ) {
                            Text(stringResource(R.string.measurement_entered_manually))
                    }
                    if (item.referenceMetrics.isNotEmpty() && !item.isPreliminary) {
                        MeasurementReferenceGroups(
                            item = item,
                            metrics = item.referenceMetrics,
                            onInfoClick = onReferenceInfoClick,
                            focusRequesters = helpFocusRequesters,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    } else {
                        MetricDetailsGrid(
                            metrics = historyAdditionalFields.map { field ->
                                MeasurementMetricPresentation(field, item.values[field])
                            },
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    item.comment?.let { fullComment ->
                        Text(
                            text = fullComment,
                            modifier = Modifier.testTag("history-comment-full-${item.id}"),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    if (item.hasProfileSyncMismatch) {
                        ScaleSyncSurface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("history-profile-mismatch-notice-${item.id}"),
                            containerColor = ScaleSyncColors.SurfaceInfo,
                            contentPadding = PaddingValues(14.dp),
                        ) {
                            Text(
                                PROFILE_SYNC_MISMATCH_HISTORY_MESSAGE,
                                color = MaterialTheme.colorScheme.secondary,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    if (item.hasFinalActions) Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = {
                                callbacks.onEditRequested(item.id, MeasurementEditorOrigin.HISTORY)
                            },
                            enabled = item.canEdit,
                            modifier = Modifier.heightIn(min = ScaleSyncDimensions.TouchTarget),
                        ) {
                            Icon(ScaleSyncIcons.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(stringResource(R.string.action_edit), modifier = Modifier.padding(start = 5.dp))
                        }
                        TextButton(
                            onClick = { callbacks.onDeleteRequested(item.id) },
                            enabled = item.canDelete,
                            modifier = Modifier
                                .heightIn(min = ScaleSyncDimensions.TouchTarget)
                                .testTag("history-delete-${item.id}"),
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        ) {
                            Icon(ScaleSyncIcons.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(stringResource(R.string.action_delete), modifier = Modifier.padding(start = 5.dp))
                        }
                    }
                    if (item.canRetry) {
                        OutlinedButton(
                            onClick = { callbacks.onRetryRequested(item.id) },
                            enabled = item.canRetry,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = ScaleSyncDimensions.TouchTarget),
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Icon(ScaleSyncIcons.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(stringResource(R.string.action_retry_sync), modifier = Modifier.padding(start = 7.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyHistoryCard() {
    ScaleSyncSurface(
        modifier = Modifier.fillMaxWidth().testTag("empty-history"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 26.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ScaleSyncSectionTitle(stringResource(R.string.measurement_empty_history))
            Text(
                stringResource(R.string.measurement_empty_history_help),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MeasurementSyncSheet(
    item: MeasurementUiItem,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.testTag("measurement-sync-sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp)
                .padding(start = 18.dp, end = 18.dp, bottom = 24.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.measurement_sync),
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = item.sync.label.resolve(LocalContext.current.resources),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                ScaleSyncIconButton(
                    icon = ScaleSyncIcons.Close,
                    contentDescription = stringResource(R.string.a11y_close),
                    onClick = onDismiss,
                )
            }

            if (item.sync.directions.isEmpty()) {
                ScaleSyncSurface(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    containerColor = ScaleSyncColors.SurfaceInfo,
                ) {
                    Text(stringResource(R.string.measurement_external_disabled))
                }
            } else {
                item.sync.directions.forEach { direction ->
                    HorizontalDivider(Modifier.padding(top = 8.dp))
                    SyncDirectionRow(direction)
                }
            }

            if (item.canRetry) {
                Button(
                    onClick = onRetry,
                    enabled = !item.isOperationInProgress,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp)
                        .heightIn(min = ScaleSyncDimensions.TouchTarget)
                        .testTag("sync-retry"),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Icon(ScaleSyncIcons.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.action_retry), modifier = Modifier.padding(start = 7.dp))
                }
            }
        }
    }
}

@Composable
private fun SyncDirectionRow(direction: MeasurementSyncDirectionPresentation) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val resources = LocalContext.current.resources
        ScaleSyncRowIcon(icon = direction.state.icon, contentDescription = direction.state.label.resolve(resources))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(direction.label.resolve(resources), style = MaterialTheme.typography.titleSmall)
            Text(
                direction.state.label.resolve(resources),
                color = direction.state.contentColor,
                style = MaterialTheme.typography.labelMedium,
            )
            direction.message?.let { message ->
                Text(
                    message.resolve(resources),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun MeasurementEditorScreen(
    editor: MeasurementEditorState,
    callbacks: MeasurementsCallbacks,
) {
    val parsedValues = editor.draft.parsedValuesOrNull()
    Scaffold(
        modifier = Modifier.fillMaxSize().testTag("measurement-editor"),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.background.copy(alpha = 0.98f),
                contentColor = MaterialTheme.colorScheme.onBackground,
                shadowElevation = 8.dp,
            ) {
                Button(
                    onClick = {
                        parsedValues?.let { values ->
                            callbacks.onEditorSaveRequested(editor.measurementId, values)
                        }
                    },
                    enabled = editor.canSave && parsedValues != null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .imePadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .heightIn(min = ScaleSyncDimensions.TouchTarget)
                        .testTag("editor-save"),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    if (editor.isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Text(stringResource(R.string.state_saving), modifier = Modifier.padding(start = 8.dp))
                    } else {
                        Text(stringResource(R.string.action_save_changes))
                    }
                }
            }
        },
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxHeight()
                .fillMaxWidth()
                .padding(contentPadding),
            contentPadding = PaddingValues(
                horizontal = ScaleSyncDimensions.ContentPadding,
                vertical = ScaleSyncDimensions.CompactContentPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(ScaleSyncDimensions.ItemSpacing),
        ) {
            item {
                NestedScreenHeader(
                    title = stringResource(R.string.measurement_edit_title),
                    backContentDescription = stringResource(R.string.measurement_cancel_edit),
                    onBack = callbacks.onEditorDismissed,
                    enabled = !editor.isSaving,
                )
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        localizedMeasurementDateTime(editor.measuredAt),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (editor.isWeightOnly) {
                        Text(
                            text = stringResource(R.string.measurement_weight_only),
                            modifier = Modifier.testTag("editor-weight-only-label"),
                            color = MaterialTheme.colorScheme.secondary,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                    Text(
                        stringResource(R.string.measurement_immutable_fields_help),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            item {
                ScaleSyncSurface(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = ScaleSyncColors.SurfaceInfo,
                    contentPadding = PaddingValues(14.dp),
                ) {
                    Text(
                        EditorWarning,
                        color = MaterialTheme.colorScheme.secondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            items(editor.sections, key = { it.group.name }) { section ->
                EditorSection(
                    section = section,
                    editor = editor,
                    onFieldChanged = callbacks.onEditorFieldChanged,
                )
            }
            item {
                val commentValue = editor.comment.orEmpty()
                val commentInvalid = !isValidMeasurementComment(commentValue)
                val normalizedCommentLength = normalizeMeasurementComment(commentValue).orEmpty().length
                OutlinedTextField(
                    value = commentValue,
                    onValueChange = { callbacks.onEditorCommentChanged(editor.measurementId, it) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("measurement-editor-comment"),
                    label = { Text(stringResource(R.string.measurement_comment_label)) },
                    supportingText = {
                        Text(
                            text = stringResource(
                                R.string.measurement_comment_counter,
                                normalizedCommentLength,
                                MEASUREMENT_COMMENT_MAX_LENGTH,
                            ),
                        )
                        if (commentInvalid) {
                            Text(
                                text = stringResource(R.string.measurement_comment_too_long),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    },
                    isError = commentInvalid,
                    enabled = !editor.isSaving,
                )
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun EditorSection(
    section: MeasurementEditorSection,
    editor: MeasurementEditorState,
    onFieldChanged: (MeasurementField, String) -> Unit,
) {
    ScaleSyncSurface(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column {
            ScaleSyncSectionTitle(section.title.resolve(LocalContext.current.resources), modifier = Modifier.padding(top = 6.dp, bottom = 4.dp))
            section.fields.forEachIndexed { index, field ->
                if (index > 0) HorizontalDivider()
                EditorFieldRow(
                    field = field,
                    value = editor.draft[field],
                    error = editor.draft.validation(field).error,
                    enabled = !editor.isSaving,
                    onValueChange = { onFieldChanged(field, it) },
                )
            }
        }
    }
}

@Composable
private fun EditorFieldRow(
    field: MeasurementField,
    value: String,
    error: UiText?,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
    ) {
        if (maxWidth < 300.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(field.label.resolve(LocalContext.current.resources), style = MaterialTheme.typography.bodyMedium)
                EditorFieldInput(
                    field = field,
                    value = value,
                    error = error,
                    enabled = enabled,
                    onValueChange = onValueChange,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    field.label.resolve(LocalContext.current.resources),
                    modifier = Modifier.weight(1f).padding(top = 14.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
                EditorFieldInput(
                    field = field,
                    value = value,
                    error = error,
                    enabled = enabled,
                    onValueChange = onValueChange,
                    modifier = Modifier.width(154.dp),
                )
            }
        }
    }
}

@Composable
private fun EditorFieldInput(
    field: MeasurementField,
    value: String,
    error: UiText?,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val resources = LocalContext.current.resources
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .semantics { contentDescription = field.inputLabel.resolve(resources) }
            .testTag("editor-field-${field.name}"),
        enabled = enabled,
        isError = error != null,
        supportingText = error?.let { validationError ->
            { Text(validationError.resolve(resources)) }
        },
        suffix = field.unit?.let { unit ->
            { Text(unit.resolve(resources), style = MaterialTheme.typography.bodySmall) }
        },
        singleLine = true,
        shape = MaterialTheme.shapes.small,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (field.wholeNumber) KeyboardType.Number else KeyboardType.Decimal,
        ),
    )
}

@Composable
private fun NestedScreenHeader(
    title: String,
    backContentDescription: String,
    onBack: () -> Unit,
    enabled: Boolean = true,
    onAdd: (() -> Unit)? = null,
    addEnabled: Boolean = true,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = ScaleSyncDimensions.TopBarHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ScaleSyncIconButton(
            icon = ScaleSyncIcons.Back,
            contentDescription = backContentDescription,
            onClick = onBack,
            enabled = enabled,
        )
        Text(
            title,
            modifier = Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        onAdd?.let { action ->
            val addWeightDescription = stringResource(R.string.a11y_add_weight)
            TextButton(onClick = action, enabled = addEnabled, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("measurement-history-add").semantics { contentDescription = addWeightDescription }) {
                Text("+", style = MaterialTheme.typography.headlineMedium)
            }
        }
    }
}

@Composable
private fun NoLatestMeasurementState() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            ScaleSyncSurface(
                modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp).padding(16.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 26.dp),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ScaleSyncRowIcon(icon = ScaleSyncIcons.Scale, contentDescription = null)
                    ScaleSyncSectionTitle(stringResource(R.string.measurement_empty_history))
                    Text(
                        stringResource(R.string.measurement_empty_latest_help),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

@Composable
private fun MissingEditorState(onBack: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.measurement_unavailable), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onBack, modifier = Modifier.heightIn(min = ScaleSyncDimensions.TouchTarget)) {
                Text(stringResource(R.string.action_back))
            }
        }
    }
}

@Composable
private fun LoadingState(description: String) {
    Box(
        modifier = Modifier.fillMaxSize().semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator()
            Text(
                description,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun DeleteMeasurementDialog(
    confirmation: MeasurementDeleteConfirmation,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        modifier = Modifier.testTag("delete-measurement-dialog"),
        onDismissRequest = { if (!confirmation.isDeleting) onDismiss() },
        icon = { Icon(ScaleSyncIcons.Delete, contentDescription = null) },
        title = { Text(stringResource(R.string.measurement_delete_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(
                        R.string.measurement_delete_summary,
                        localizedMeasurementDateTime(confirmation.measuredAt),
                        formatDisplayValue(MeasurementField.WEIGHT_KG, confirmation.weightKg, currentAppLocale()),
                        stringResource(R.string.unit_kg),
                    ),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    stringResource(R.string.measurement_delete_warning),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !confirmation.isDeleting,
                modifier = Modifier
                    .heightIn(min = ScaleSyncDimensions.TouchTarget)
                    .testTag("delete-measurement-confirm"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(if (confirmation.isDeleting) stringResource(R.string.state_deleting) else stringResource(R.string.action_delete))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !confirmation.isDeleting,
                modifier = Modifier.heightIn(min = ScaleSyncDimensions.TouchTarget),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

private val MeasurementSyncPresentationState.icon: ImageVector
    get() = when (this) {
        MeasurementSyncPresentationState.LOCAL_ONLY -> ScaleSyncIcons.LocalDevice
        MeasurementSyncPresentationState.ERROR -> ScaleSyncIcons.Warning
        MeasurementSyncPresentationState.PENDING -> ScaleSyncIcons.Pending
        MeasurementSyncPresentationState.SYNCED -> ScaleSyncIcons.Success
    }

private val MeasurementSyncPresentationState.tone: ScaleSyncStatusTone
    get() = when (this) {
        MeasurementSyncPresentationState.LOCAL_ONLY -> ScaleSyncStatusTone.Local
        MeasurementSyncPresentationState.ERROR -> ScaleSyncStatusTone.Error
        MeasurementSyncPresentationState.PENDING -> ScaleSyncStatusTone.Pending
        MeasurementSyncPresentationState.SYNCED -> ScaleSyncStatusTone.Success
    }

private val MeasurementSyncPresentationState.contentColor: Color
    @Composable get() = when (this) {
        MeasurementSyncPresentationState.LOCAL_ONLY -> ScaleSyncColors.Local
        MeasurementSyncPresentationState.ERROR -> MaterialTheme.colorScheme.error
        MeasurementSyncPresentationState.PENDING -> ScaleSyncColors.Warning
        MeasurementSyncPresentationState.SYNCED -> MaterialTheme.colorScheme.primary
    }

@Composable
private fun historySubtitle(item: MeasurementUiItem): String = listOf(
    MeasurementMetricPresentation(
        MeasurementField.BODY_FAT_PERCENT,
        item.values.bodyFatPercent,
    ).displayValue().let { stringResource(R.string.measurement_history_fat, it) },
    MeasurementMetricPresentation(
        MeasurementField.MUSCLE_MASS_KG,
        item.values.muscleMassKg,
    ).displayValue().let { stringResource(R.string.measurement_history_muscle, it) },
    MeasurementMetricPresentation(
        MeasurementField.BMI,
        item.values.bmi,
    ).displayValue().let { stringResource(R.string.measurement_history_bmi, it) },
).joinToString(" · ")

@Composable
private fun MeasurementMetricPresentation.displayValue(): String {
    val locale = currentAppLocale()
    if (value == null) return MissingMeasurementValue
    if (field == MeasurementField.WEIGHT_KG) return formatWeight(value, locale)
    val formatted = formatDisplayValue(field, value, locale)
    val resolvedUnit = unit?.resolve(LocalContext.current.resources) ?: return formatted
    return stringResource(R.string.measurement_value_with_unit, formatted, resolvedUnit)
}

@Composable
private fun formatWeightDelta(delta: Double?): String {
    val locale = currentAppLocale()
    return when {
        delta == null -> stringResource(R.string.measurement_first_measurement)
        kotlin.math.abs(delta) < 0.000_001 -> stringResource(R.string.measurement_weight_no_change)
        else -> {
            val prefix = if (delta > 0) "+" else "−"
            val value = formatDisplayValue(MeasurementField.WEIGHT_KG, kotlin.math.abs(delta), locale)
            stringResource(R.string.measurement_value_with_unit, "$prefix$value", stringResource(R.string.unit_kg))
        }
    }
}

private fun formatDisplayValue(
    field: MeasurementField,
    value: Double?,
    locale: Locale = Locale.getDefault(),
): String {
    if (value == null) return MissingMeasurementValue
    if (field == MeasurementField.WEIGHT_KG) return formatWeight(value, locale)
    return NumberFormat.getNumberInstance(locale).run {
        minimumFractionDigits = 0
        maximumFractionDigits = field.decimalPlaces
        isGroupingUsed = true
        format(value)
    }
}

fun formatMeasurementDateTime(
    instant: Instant,
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String = DateTimeFormatter
    .ofPattern("dd.MM.yyyy HH:mm:ss", locale)
    .format(Instant.ofEpochSecond(instant.epochSecond).atZone(zoneId))

@Composable
private fun localizedMeasurementDateTime(
    instant: Instant,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String = formatMeasurementDateTime(instant, zoneId, currentAppLocale())

fun formatMeasurementValue(
    field: MeasurementField,
    value: Double,
    locale: Locale = Locale.getDefault(),
): String = String.format(locale, ".${field.decimalPlaces}f".let { "%$it" }, value)
