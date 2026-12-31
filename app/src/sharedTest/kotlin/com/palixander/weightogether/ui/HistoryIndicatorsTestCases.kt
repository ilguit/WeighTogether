package com.palixander.weightogether.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.palixander.weightogether.domain.MeasurementOrigin
import com.palixander.weightogether.measurements.*
import com.palixander.weightogether.ui.components.ScaleSyncSurface
import com.palixander.weightogether.ui.profiles.PetHistoryMeasurementDetails
import com.palixander.weightogether.ui.profiles.PetHistoryMeasurementUi
import com.palixander.weightogether.ui.theme.ScaleSyncTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

abstract class HistoryIndicatorsTestCases {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun expandingUneditedFullHistoryDoesNotLeaveBlankWeightLane() {
        val expanded = mutableStateOf(false)
        composeRule.setContent {
            ScaleSyncTheme {
                Column(Modifier.width(360.dp)) {
                    MeasurementHistoryCard(human(MeasurementOrigin.SCALE, false), expanded.value,
                        { expanded.value = it }, {}, MeasurementsCallbacks.None, { _, _ -> }, mutableMapOf())
                }
            }
        }
        val collapsed = composeRule.onNodeWithTag("history-toggle-human").getUnclippedBoundsInRoot()
        composeRule.runOnIdle { expanded.value = true }
        val open = composeRule.onNodeWithTag("history-toggle-human").getUnclippedBoundsInRoot()
        assertTrue(open.bottom - open.top < collapsed.bottom - collapsed.top)
        composeRule.onNodeWithTag("history-header-weight-human", true).assertDoesNotExist()
        composeRule.onNodeWithTag("history-human-indicators").assertDoesNotExist()
    }

    @Test
    fun indicatorsFollowWeightOrExpandedDateWithoutAReservedLane() {
        val expanded = mutableStateOf(false)
        composeRule.setContent {
            ScaleSyncTheme {
                Column(Modifier.width(360.dp)) {
                    MeasurementHistoryCard(human(MeasurementOrigin.MANUAL, true), expanded.value,
                        { expanded.value = it }, {}, MeasurementsCallbacks.None, { _, _ -> }, mutableMapOf())
                    ScaleSyncSurface {
                        PetHistoryMeasurementDetails(pet(MeasurementOrigin.MANUAL, true), true, {}, {})
                    }
                }
            }
        }
        assertAdjacent("history-header-weight-human", "history-human-indicators")
        assertAdjacent("pet-history-weight-pet", "pet-history-pet-indicators")
        composeRule.runOnIdle { expanded.value = true }
        composeRule.onNodeWithTag("history-header-weight-human", true).assertDoesNotExist()
        assertAdjacent("history-header-date-human", "history-human-indicators")
    }

    @Test
    fun originAndEditMatrixKeepsHumanAndPetGeometryAtNarrowWidthsAndLargeFont() {
        val origin = mutableStateOf(MeasurementOrigin.SCALE)
        val edited = mutableStateOf(false)
        val width = mutableStateOf(320.dp)
        val fontScale = mutableStateOf(1f)
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale.value)) {
                ScaleSyncTheme {
                    Column(Modifier.width(width.value)) {
                        MeasurementHistoryCard(human(origin.value, edited.value), false, {}, {},
                            MeasurementsCallbacks.None, { _, _ -> }, mutableMapOf())
                        ScaleSyncSurface(Modifier.testTag("pet-card")) {
                            PetHistoryMeasurementDetails(pet(origin.value, edited.value), true, {}, {})
                        }
                    }
                }
            }
        }
        for (w in listOf(320.dp, 360.dp)) for (scale in listOf(1f, 2f)) {
            composeRule.runOnIdle { width.value = w; fontScale.value = scale; origin.value = MeasurementOrigin.SCALE; edited.value = false }
            val humanBounds = composeRule.onNodeWithTag("history-card-human").getUnclippedBoundsInRoot()
            val petBounds = composeRule.onNodeWithTag("pet-card").getUnclippedBoundsInRoot()
            val weightBounds = composeRule.onNodeWithTag("history-header-weight-human", true).getUnclippedBoundsInRoot()
            for (o in MeasurementOrigin.entries) for (e in listOf(false, true)) {
                composeRule.runOnIdle { origin.value = o; edited.value = e }
                assertEquals(humanBounds, composeRule.onNodeWithTag("history-card-human").getUnclippedBoundsInRoot())
                assertEquals(petBounds, composeRule.onNodeWithTag("pet-card").getUnclippedBoundsInRoot())
                assertEquals(weightBounds, composeRule.onNodeWithTag("history-header-weight-human", true).getUnclippedBoundsInRoot())
                for (prefix in listOf("history-human", "pet-history-pet")) {
                    val manual = composeRule.onNodeWithTag("$prefix-manual-origin", true)
                    val edit = composeRule.onNodeWithTag("$prefix-manually-edited", true)
                    if (o == MeasurementOrigin.MANUAL) manual.assertExists() else manual.assertDoesNotExist()
                    if (e) edit.assertExists() else edit.assertDoesNotExist()
                    val button = composeRule.onNodeWithTag("$prefix-indicators")
                    if (o == MeasurementOrigin.MANUAL || e) {
                        val expected = listOfNotNull("Введено вручную".takeIf { o == MeasurementOrigin.MANUAL }, "Изменено вручную".takeIf { e }).joinToString(". ")
                        button.assertContentDescriptionEquals(expected)
                        val bounds = button.getUnclippedBoundsInRoot()
                        assertEquals(if (o == MeasurementOrigin.MANUAL && e) 44.dp else 20.dp, bounds.right - bounds.left)
                        assertEquals(24.dp, bounds.bottom - bounds.top)
                        val iconBounds = listOfNotNull(
                            manual.takeIf { o == MeasurementOrigin.MANUAL }?.getUnclippedBoundsInRoot(),
                            edit.takeIf { e }?.getUnclippedBoundsInRoot(),
                        )
                        iconBounds.forEach { icon ->
                            assertEquals(bounds.bottom.value, icon.bottom.value, 0.01f)
                        }
                        if (iconBounds.size == 2) {
                            assertEquals(iconBounds[0].bottom.value, iconBounds[1].bottom.value, 0.01f)
                        }
                    } else button.assertDoesNotExist()
                }
            }
        }
    }

    @Test
    fun expandedTouchTargetExplainsBothFlagsRestoresFocusAndLeavesOtherActionsReachable() {
        val expanded = mutableStateOf(false)
        var edits = 0
        var deletes = 0
        composeRule.setContent {
            ScaleSyncTheme {
                Column(Modifier.width(360.dp)) {
                    MeasurementHistoryCard(human(MeasurementOrigin.MANUAL, true), expanded.value,
                        { expanded.value = it }, {}, MeasurementsCallbacks.None, { _, _ -> }, mutableMapOf())
                    ScaleSyncSurface {
                        PetHistoryMeasurementDetails(pet(MeasurementOrigin.MANUAL, true), true, { edits++ }, { deletes++ })
                    }
                }
            }
        }
        val humanButton = composeRule.onNodeWithTag("history-human-indicators")
        // Ten pixels above the visible 24 dp control: exercise actual expanded hit testing.
        humanButton.performTouchInput { click(Offset(center.x, -10f)) }
        composeRule.onNodeWithText("Введено вручную. Изменено вручную").assertIsDisplayed()
        composeRule.onNodeWithTag("history-human-indicators-dismiss").performClick()
        humanButton.assertIsFocused()
        composeRule.runOnIdle { assertEquals(false, expanded.value) }
        composeRule.onNodeWithTag("history-toggle-human").performTouchInput { click(Offset(8f, 8f)) }
        composeRule.runOnIdle { assertEquals(true, expanded.value) }
        humanButton.assertIsDisplayed()
        composeRule.onNodeWithTag("history-manual-notice-human").assertExists()
        composeRule.onNodeWithTag("history-toggle-human").performTouchInput { click(Offset(8f, 8f)) }
        val petButton = composeRule.onNodeWithTag("pet-history-pet-indicators")
        petButton.performTouchInput { click(Offset(center.x, height + 10f)) }
        composeRule.onNodeWithText("Введено вручную. Изменено вручную").assertIsDisplayed()
        composeRule.onNodeWithTag("pet-history-pet-indicators-dismiss").performClick()
        petButton.assertIsFocused()
        composeRule.onNodeWithTag("pet-history-edit-pet").performTouchInput { click() }
        composeRule.onNodeWithTag("pet-history-delete-pet").performTouchInput { click() }
        composeRule.runOnIdle { assertEquals(1, edits); assertEquals(1, deletes) }
        val button = petButton.getUnclippedBoundsInRoot()
        val edit = composeRule.onNodeWithTag("pet-history-edit-pet").getUnclippedBoundsInRoot()
        assertTrue(button.right <= edit.left)
    }

    @Test
    fun commentedPetMeasurementKeepsWeightAndIndicatorGeometryAndDismissPanelWorks() {
        val origin = mutableStateOf(MeasurementOrigin.SCALE)
        val edited = mutableStateOf(false)
        val expanded = mutableStateOf(false)
        val width = mutableStateOf(320.dp)
        val fontScale = mutableStateOf(1f)
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale.value)) {
                ScaleSyncTheme {
                    Column(Modifier.width(width.value)) {
                        ScaleSyncSurface(Modifier.testTag("pet-card")) {
                            PetHistoryMeasurementDetails(
                                measurement = pet(origin.value, edited.value, comment = "Комментарий к замеру"),
                                actionsEnabled = true,
                                onEdit = {},
                                onDelete = {},
                                expanded = expanded.value,
                                onToggleExpanded = { expanded.value = !expanded.value },
                            )
                        }
                    }
                }
            }
        }
        for (w in listOf(320.dp, 360.dp)) for (scale in listOf(1f, 2f)) {
            composeRule.runOnIdle {
                width.value = w
                fontScale.value = scale
                origin.value = MeasurementOrigin.SCALE
                edited.value = false
                expanded.value = false
            }
            val weightBounds = composeRule.onNodeWithTag("pet-history-weight-pet", true).getUnclippedBoundsInRoot()
            val toggleBounds = composeRule.onNodeWithTag("pet-history-toggle-pet").getUnclippedBoundsInRoot()
            // Device densities may round dp sizes to whole pixels (e.g. 20dp = 20.19dp at 420dpi).
            assertTrue(toggleBounds.bottom - toggleBounds.top >= 48.dp - 1.dp)
            val commentBounds = composeRule.onNodeWithTag("pet-history-comment-pet", true).getUnclippedBoundsInRoot()
            assertTrue(commentBounds.right.value <= toggleBounds.right.value + 1f)
            assertTrue(commentBounds.top.value >= toggleBounds.top.value - 1f && commentBounds.bottom.value <= toggleBounds.bottom.value + 1f)
            for (o in MeasurementOrigin.entries) for (e in listOf(false, true)) {
                composeRule.runOnIdle { origin.value = o; edited.value = e }
                assertEquals(weightBounds, composeRule.onNodeWithTag("pet-history-weight-pet", true).getUnclippedBoundsInRoot())
                val button = composeRule.onNodeWithTag("pet-history-pet-indicators")
                if (o == MeasurementOrigin.MANUAL || e) {
                    button.assertExists()
                    val bounds = button.getUnclippedBoundsInRoot()
                    assertEquals(if (o == MeasurementOrigin.MANUAL && e) 44f else 20f, (bounds.right - bounds.left).value, 1f)
                    assertEquals(24f, (bounds.bottom - bounds.top).value, 1f)
                } else button.assertDoesNotExist()
            }
            composeRule.runOnIdle { origin.value = MeasurementOrigin.MANUAL; edited.value = true }
            // At narrow width the center of the toggle row is covered by the indicator buttons,
            // so invoke the toggle's own click action instead of a coordinate touch.
            composeRule.onNodeWithTag("pet-history-toggle-pet")
                .performSemanticsAction(SemanticsActions.OnClick) { it() }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("pet-history-comment-full-pet").assertIsDisplayed()
            composeRule.onNodeWithTag("pet-history-comment-pet", true).assertDoesNotExist()
            val expandedWeightBounds = composeRule.onNodeWithTag("pet-history-weight-pet", true).getUnclippedBoundsInRoot()
            assertEquals(
                (weightBounds.right - weightBounds.left).value,
                (expandedWeightBounds.right - expandedWeightBounds.left).value,
                1f,
            )
            val expandedIndicatorBounds = composeRule.onNodeWithTag("pet-history-pet-indicators").getUnclippedBoundsInRoot()
            assertEquals(44f, (expandedIndicatorBounds.right - expandedIndicatorBounds.left).value, 1f)
            assertEquals(24f, (expandedIndicatorBounds.bottom - expandedIndicatorBounds.top).value, 1f)
            assertTrue(expandedWeightBounds.top < expandedIndicatorBounds.bottom && expandedWeightBounds.bottom > expandedIndicatorBounds.top)
            assertTrue(expandedWeightBounds.right.value <= expandedIndicatorBounds.left.value + 1f)
            composeRule.runOnIdle { expanded.value = false }

            val petButton = composeRule.onNodeWithTag("pet-history-pet-indicators")
            petButton.performClick()
            composeRule.onNodeWithText("Введено вручную. Изменено вручную").assertIsDisplayed()
            composeRule.onNodeWithTag("pet-history-pet-indicators-dismiss").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Введено вручную. Изменено вручную").assertDoesNotExist()
            petButton.assertIsDisplayed()
            composeRule.runOnIdle { assertEquals(false, expanded.value) }
        }
    }

    private fun assertAdjacent(leadingTag: String, indicatorTag: String) {
        val leading = composeRule.onNodeWithTag(leadingTag, true).getUnclippedBoundsInRoot()
        val indicator = composeRule.onNodeWithTag(indicatorTag).getUnclippedBoundsInRoot()
        assertEquals(4.dp, indicator.left - leading.right)
        assertTrue(indicator.top < leading.bottom && indicator.bottom > leading.top)
    }

}

internal fun human(origin: MeasurementOrigin, edited: Boolean) = MeasurementUiItem(
        id = "human", measuredAtEpochSecond = 1_789_000_000,
        values = MeasurementUiValues(72.125, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null),
        sync = MeasurementSyncPresentation(MeasurementSyncPresentationState.LOCAL_ONLY, emptyList(), false),
        origin = origin, isManuallyEdited = edited,
    )

internal fun pet(origin: MeasurementOrigin, edited: Boolean, comment: String? = null) = PetHistoryMeasurementUi(
        "pet", 1_789_000_000, "09.09.2026, 12:00", 4.125, "4,125 кг", origin, edited, comment,
    )
