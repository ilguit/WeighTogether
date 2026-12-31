package com.palixander.weightogether.ui.profiles

import com.palixander.weightogether.R
import com.palixander.weightogether.charts.ChartDateRange
import com.palixander.weightogether.domain.PartialBirthDate
import com.palixander.weightogether.domain.PetId
import com.palixander.weightogether.domain.PetMeasurement
import com.palixander.weightogether.domain.ageAt
import com.palixander.weightogether.ui.text.UiText
import java.time.Instant
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PetHistoryAgeGroupsTest {
    private val petId = PetId("pet")
    private val exactBirthDate = PartialBirthDate.Day(LocalDate.of(2026, 1, 1))

    @Test
    fun `exact birth date follows day week month and year thresholds`() {
        val cases = listOf(
            LocalDate.of(2026, 1, 1) to Triple("day", 0L, 0L),
            LocalDate.of(2026, 1, 14) to Triple("day", 13L, 13L),
            LocalDate.of(2026, 1, 15) to Triple("week", 2L, 2L),
            LocalDate.of(2026, 3, 31) to Triple("week", 12L, 12L),
            LocalDate.of(2026, 4, 1) to Triple("month", 3L, 3L),
            LocalDate.of(2028, 1, 1) to Triple("year", 2L, 2L),
        )

        cases.forEach { (date, expected) ->
            val (unit, minimum, maximum) = expected
            val group = petAgeGroup(exactBirthDate, date)
            assertEquals(groupKey(unit, minimum, maximum), group.key)
            assertEquals(petAgeLabel(exactBirthDate, date), group.title)
        }
        assertEquals(
            UiText.Resource(
                R.string.pet_profile_age_exact,
                listOf(0L, UiText.Plural(R.plurals.pet_profile_age_days, 0)),
            ),
            petAgeGroup(exactBirthDate, LocalDate.of(2026, 1, 1)).title,
        )
        assertEquals(
            UiText.Resource(
                R.string.pet_profile_age_exact,
                listOf(2L, UiText.Plural(R.plurals.pet_profile_age_weeks, 2)),
            ),
            petAgeGroup(exactBirthDate, LocalDate.of(2026, 1, 15)).title,
        )
    }

    @Test
    fun `partial birth dates keep precision and interval labels`() {
        val monthBirth = PartialBirthDate.Month(YearMonth.of(2024, 5))
        val monthGroup = petAgeGroup(monthBirth, LocalDate.of(2024, 6, 15))
        assertEquals(groupKey("month", 0L, 1L), monthGroup.key)
        assertEquals(
            UiText.Resource(
                R.string.pet_profile_age_range,
                listOf(0L, 1L, UiText.Plural(R.plurals.pet_profile_age_months, 1)),
            ),
            monthGroup.title,
        )
        assertEquals(petAgeLabel(monthBirth, LocalDate.of(2024, 6, 15)), monthGroup.title)

        val yearBirth = PartialBirthDate.Year(Year.of(2020))
        val yearGroup = petAgeGroup(yearBirth, LocalDate.of(2024, 6, 15))
        assertEquals(groupKey("year", 3L, 4L), yearGroup.key)
        assertEquals(petAgeLabel(yearBirth, LocalDate.of(2024, 6, 15)), yearGroup.title)

        val exactYearGroup = petAgeGroup(yearBirth, LocalDate.of(2024, 12, 31))
        assertEquals(groupKey("year", 4L, 4L), exactYearGroup.key)
        assertEquals(
            UiText.Resource(
                R.string.pet_profile_age_exact,
                listOf(4L, UiText.Plural(R.plurals.pet_profile_age_years, 4)),
            ),
            exactYearGroup.title,
        )
    }

    @Test
    fun `adult month precision rounds to exact years`() {
        val birthDate = PartialBirthDate.Month(YearMonth.of(2020, 5))
        val referenceDate = LocalDate.of(2026, 7, 31)

        val group = petAgeGroup(birthDate, referenceDate)

        assertEquals(groupKey("year", 6L, 6L), group.key)
        val expectedTitle = UiText.Resource(
            R.string.pet_profile_age_exact,
            listOf(6L, UiText.Plural(R.plurals.pet_profile_age_years, 6)),
        )
        assertEquals(expectedTitle, group.title)
        assertEquals(expectedTitle, petAgeLabel(birthDate, referenceDate))
    }

    @Test
    fun `adult month precision rounds to a year range`() {
        val birthDate = PartialBirthDate.Month(YearMonth.of(2020, 5))
        val referenceDate = LocalDate.of(2026, 5, 15)

        val group = petAgeGroup(birthDate, referenceDate)

        assertEquals(groupKey("year", 5L, 6L), group.key)
        val expectedTitle = UiText.Resource(
            R.string.pet_profile_age_range,
            listOf(5L, 6L, UiText.Plural(R.plurals.pet_profile_age_years, 6)),
        )
        assertEquals(expectedTitle, group.title)
        assertEquals(expectedTitle, petAgeLabel(birthDate, referenceDate))
    }

    @Test
    fun `month precision switches from months to years at twenty four months`() {
        val birthDate = PartialBirthDate.Month(YearMonth.of(2024, 5))

        // Just below the threshold the age is still shown in months. The minimum is
        // 22 complete months because the latest possible birth date is 2024-05-31
        // (ChronoUnit.MONTHS between 2024-05-31 and 2026-04-30 is 22, while
        // between the earliest date 2024-05-01 and 2026-04-30 it is 23).
        val belowThreshold = petAgeGroup(birthDate, LocalDate.of(2026, 4, 30))
        assertEquals(groupKey("month", 22L, 23L), belowThreshold.key)
        assertEquals(
            UiText.Resource(
                R.string.pet_profile_age_range,
                listOf(22L, 23L, UiText.Plural(R.plurals.pet_profile_age_months, 23)),
            ),
            belowThreshold.title,
        )
        assertEquals(belowThreshold.title, petAgeLabel(birthDate, LocalDate.of(2026, 4, 30)))

        // At the threshold (maximum 24 months) the age switches to years, with a
        // minimum of 1 year -- never a "0-1 year" range.
        val atThreshold = petAgeGroup(birthDate, LocalDate.of(2026, 5, 1))
        assertEquals(groupKey("year", 1L, 2L), atThreshold.key)
        assertEquals(
            UiText.Resource(
                R.string.pet_profile_age_range,
                listOf(1L, 2L, UiText.Plural(R.plurals.pet_profile_age_years, 2)),
            ),
            atThreshold.title,
        )
        assertEquals(atThreshold.title, petAgeLabel(birthDate, LocalDate.of(2026, 5, 1)))

        val atTwoYears = petAgeGroup(birthDate, LocalDate.of(2026, 5, 31))
        assertEquals(groupKey("year", 2L, 2L), atTwoYears.key)
        assertEquals(
            UiText.Resource(
                R.string.pet_profile_age_exact,
                listOf(2L, UiText.Plural(R.plurals.pet_profile_age_years, 2)),
            ),
            atTwoYears.title,
        )
        assertEquals(atTwoYears.title, petAgeLabel(birthDate, LocalDate.of(2026, 5, 31)))
    }

    @Test
    fun `young month precision keeps months below the year threshold`() {
        val youngGroup = petAgeGroup(
            PartialBirthDate.Month(YearMonth.of(2024, 5)),
            LocalDate.of(2024, 6, 15),
        )
        assertEquals(groupKey("month", 0L, 1L), youngGroup.key)
        assertEquals(
            UiText.Resource(
                R.string.pet_profile_age_range,
                listOf(0L, 1L, UiText.Plural(R.plurals.pet_profile_age_months, 1)),
            ),
            youngGroup.title,
        )

        val newbornGroup = petAgeGroup(
            PartialBirthDate.Month(YearMonth.of(2026, 2)),
            LocalDate.of(2026, 2, 1),
        )
        assertEquals(groupKey("month", 0L, 0L), newbornGroup.key)
        assertEquals(
            UiText.Resource(
                R.string.pet_profile_age_exact,
                listOf(0L, UiText.Plural(R.plurals.pet_profile_age_months, 0)),
            ),
            newbornGroup.title,
        )
    }

    @Test
    fun `dates before the earliest possible birth date form a separate non age group`() {
        val cases = listOf(
            PartialBirthDate.Day(LocalDate.of(2026, 1, 10)) to LocalDate.of(2026, 1, 9),
            PartialBirthDate.Month(YearMonth.of(2026, 2)) to LocalDate.of(2026, 1, 31),
            PartialBirthDate.Year(Year.of(2026)) to LocalDate.of(2025, 12, 31),
        )

        cases.forEach { (birthDate, date) ->
            val group = petAgeGroup(birthDate, date)
            assertEquals("before-birth-date", group.key)
            assertEquals(BEFORE_BIRTH_DATE_AGE_GROUP_KEY, group.key)
            assertEquals(UiText.Resource(R.string.pet_history_age_before_birth), group.title)
            assertThrows(IllegalArgumentException::class.java) { birthDate.ageAt(date) }
        }

        assertEquals(
            groupKey("day", 0L, 0L),
            petAgeGroup(PartialBirthDate.Day(LocalDate.of(2026, 1, 10)), LocalDate.of(2026, 1, 10)).key,
        )
        assertEquals(
            groupKey("month", 0L, 0L),
            petAgeGroup(PartialBirthDate.Month(YearMonth.of(2026, 2)), LocalDate.of(2026, 2, 1)).key,
        )
        assertEquals(
            groupKey("year", 0L, 0L),
            petAgeGroup(PartialBirthDate.Year(Year.of(2026)), LocalDate.of(2026, 1, 1)).key,
        )
    }

    @Test
    fun `presentation without birth date keeps flat rows and no headers`() {
        val (content, _) = petHistoryPresentation(
            listOf(
                measurement("newer", "2026-03-20T10:00:00Z"),
                measurement("older", "2026-03-19T10:00:00Z"),
            ),
            ChartDateRange(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31)),
            ZoneOffset.UTC,
            Locale.US,
        )

        val rows = (content as PetHistoryContent.Multiple).measurements
        assertTrue(rows.all { it.ageGroup == null })
        val entries = petHistoryListEntries(rows)
        assertEquals(listOf("newer", "older"), entries.map { (it as PetHistoryListEntry.Measurement).measurement.id })
    }

    @Test
    fun `presentation groups adjacent rows by age with newest group first and before birth last`() {
        val (content, _) = petHistoryPresentation(
            listOf(
                measurement("a", "2026-01-20T10:00:00Z"),
                measurement("b", "2026-01-18T10:00:00Z"),
                measurement("c", "2026-01-11T10:00:00Z"),
                measurement("d", "2026-01-10T10:00:00Z"),
                measurement("e", "2026-01-03T10:00:00Z"),
                measurement("f", "2025-12-31T10:00:00Z"),
            ),
            ChartDateRange(LocalDate.of(2025, 12, 1), LocalDate.of(2026, 3, 31)),
            ZoneOffset.UTC,
            Locale.US,
            birthDate = exactBirthDate,
        )

        val rows = (content as PetHistoryContent.Multiple).measurements
        assertEquals(listOf("a", "b", "c", "d", "e", "f"), rows.map { it.id })
        assertEquals(groupKey("week", 2L, 2L), rows[0].ageGroup?.key)
        assertEquals(groupKey("week", 2L, 2L), rows[1].ageGroup?.key)
        assertEquals(rows[0].ageGroup, rows[1].ageGroup)
        assertEquals(groupKey("day", 10L, 10L), rows[2].ageGroup?.key)
        assertEquals(groupKey("day", 9L, 9L), rows[3].ageGroup?.key)
        assertEquals(groupKey("day", 2L, 2L), rows[4].ageGroup?.key)
        assertEquals(BEFORE_BIRTH_DATE_AGE_GROUP_KEY, rows[5].ageGroup?.key)

        val twoWeeks = petAgeGroup(exactBirthDate, LocalDate.of(2026, 1, 20))
        assertEquals(
            listOf(
                PetHistoryListEntry.AgeHeader(twoWeeks, firstMeasurementId = "a"),
                PetHistoryListEntry.Measurement(rows[0]),
                PetHistoryListEntry.Measurement(rows[1]),
                PetHistoryListEntry.AgeHeader(petAgeGroup(exactBirthDate, LocalDate.of(2026, 1, 11)), firstMeasurementId = "c"),
                PetHistoryListEntry.Measurement(rows[2]),
                PetHistoryListEntry.AgeHeader(petAgeGroup(exactBirthDate, LocalDate.of(2026, 1, 10)), firstMeasurementId = "d"),
                PetHistoryListEntry.Measurement(rows[3]),
                PetHistoryListEntry.AgeHeader(petAgeGroup(exactBirthDate, LocalDate.of(2026, 1, 3)), firstMeasurementId = "e"),
                PetHistoryListEntry.Measurement(rows[4]),
                PetHistoryListEntry.AgeHeader(petAgeGroup(exactBirthDate, LocalDate.of(2025, 12, 31)), firstMeasurementId = "f"),
                PetHistoryListEntry.Measurement(rows[5]),
            ),
            petHistoryListEntries(rows),
        )
    }

    @Test
    fun `history groups adult month measurements in the same rounded year under one header`() {
        val birthDate = PartialBirthDate.Month(YearMonth.of(2020, 5))
        val (content, _) = petHistoryPresentation(
            listOf(
                measurement("newer", "2026-07-31T10:00:00Z"),
                measurement("older", "2026-06-20T10:00:00Z"),
            ),
            ChartDateRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31)),
            ZoneOffset.UTC,
            Locale.US,
            birthDate = birthDate,
        )

        val rows = (content as PetHistoryContent.Multiple).measurements
        assertEquals(listOf("newer", "older"), rows.map { it.id })
        assertTrue(rows.all { it.ageGroup?.key == groupKey("year", 6L, 6L) })
        assertEquals(rows[0].ageGroup, rows[1].ageGroup)

        val entries = petHistoryListEntries(rows)
        val headers = entries.filterIsInstance<PetHistoryListEntry.AgeHeader>()
        assertEquals(1, headers.size)
        assertEquals(groupKey("year", 6L, 6L), headers.single().group.key)
        assertEquals(petAgeGroup(birthDate, LocalDate.of(2026, 7, 31)).title, headers.single().group.title)
        assertEquals("newer", headers.single().firstMeasurementId)
    }

    @Test
    fun `history splits adult month measurements across the rounded year boundary into two headers`() {
        val birthDate = PartialBirthDate.Month(YearMonth.of(2020, 5))
        val (content, _) = petHistoryPresentation(
            listOf(
                measurement("after-boundary", "2026-06-20T10:00:00Z"),
                measurement("before-boundary", "2026-03-15T10:00:00Z"),
            ),
            ChartDateRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31)),
            ZoneOffset.UTC,
            Locale.US,
            birthDate = birthDate,
        )

        val rows = (content as PetHistoryContent.Multiple).measurements
        assertEquals(listOf("after-boundary", "before-boundary"), rows.map { it.id })
        assertEquals(groupKey("year", 6L, 6L), rows[0].ageGroup?.key)
        assertEquals(groupKey("year", 5L, 5L), rows[1].ageGroup?.key)

        val entries = petHistoryListEntries(rows)
        val headers = entries.filterIsInstance<PetHistoryListEntry.AgeHeader>()
        assertEquals(2, headers.size)
        assertEquals(
            listOf(groupKey("year", 6L, 6L), groupKey("year", 5L, 5L)),
            headers.map { it.group.key },
        )
        assertEquals(listOf("after-boundary", "before-boundary"), headers.map { it.firstMeasurementId })
    }

    @Test
    fun `list entries render one header per visible group slice and after expansion`() {
        val measurements = (1..25).map { day ->
            val id = "m%02d".format(day)
            measurement(id, "2026-04-%02dT10:00:00Z".format(day))
        }
        val (content, _) = petHistoryPresentation(
            measurements,
            ChartDateRange(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 30)),
            ZoneOffset.UTC,
            Locale.US,
            birthDate = exactBirthDate,
        )

        val rows = (content as PetHistoryContent.Multiple).measurements
        assertEquals(25, rows.size)
        assertTrue(rows.all { it.ageGroup?.key == groupKey("month", 3L, 3L) })

        val allEntries = petHistoryListEntries(rows)
        assertEquals(26, allEntries.size)
        assertEquals(1, allEntries.count { it is PetHistoryListEntry.AgeHeader })
        assertEquals(
            PetHistoryListEntry.AgeHeader(rows.first().ageGroup!!, firstMeasurementId = "m25"),
            allEntries.first(),
        )

        val firstSlice = petHistoryListEntries(rows.drop(10).take(10))
        assertEquals(11, firstSlice.size)
        assertEquals(1, firstSlice.count { it is PetHistoryListEntry.AgeHeader })
        assertEquals(
            PetHistoryListEntry.AgeHeader(rows[10].ageGroup!!, firstMeasurementId = rows[10].id),
            firstSlice.first(),
        )
        assertEquals(rows.drop(10).take(10), firstSlice.filterIsInstance<PetHistoryListEntry.Measurement>().map { it.measurement })

        val lastSlice = petHistoryListEntries(rows.drop(15).take(10))
        assertEquals(1, lastSlice.count { it is PetHistoryListEntry.AgeHeader })
        assertEquals(
            PetHistoryListEntry.AgeHeader(rows[15].ageGroup!!, firstMeasurementId = rows[15].id),
            lastSlice.first(),
        )

        val expanded = petHistoryListEntries(rows)
        assertEquals(1, expanded.count { it is PetHistoryListEntry.AgeHeader })
        assertEquals(
            PetHistoryListEntry.AgeHeader(rows.first().ageGroup!!, firstMeasurementId = "m25"),
            expanded.first(),
        )
    }

    @Test
    fun `extreme instants fall back safely for age grouping`() {
        val birthDate = PartialBirthDate.Day(LocalDate.of(2020, 1, 1))
        val ordinary = measurement("ordinary", "2026-03-20T10:00:00Z")
        val minimum = measurement("minimum", "2026-03-20T10:00:00Z").copy(measuredAt = Instant.MIN)
        val maximum = measurement("maximum", "2026-03-20T10:00:00Z").copy(measuredAt = Instant.MAX)

        val (content, _) = petHistoryPresentation(
            listOf(ordinary, minimum, maximum),
            ChartDateRange(LocalDate.of(2020, 1, 1), LocalDate.MAX),
            ZoneOffset.UTC,
            Locale.US,
            includeAll = true,
            birthDate = birthDate,
        )

        val rows = (content as PetHistoryContent.Multiple).measurements
        assertEquals(listOf("maximum", "ordinary", "minimum"), rows.map { it.id })
        assertEquals(petAgeGroup(birthDate, LocalDate.MAX), rows[0].ageGroup)
        assertEquals(petAgeGroup(birthDate, LocalDate.of(2026, 3, 20)), rows[1].ageGroup)
        assertEquals(BEFORE_BIRTH_DATE_AGE_GROUP_KEY, rows[2].ageGroup?.key)
    }

    @Test
    fun `presentation keeps single measurement row age group`() {
        val (content, _) = petHistoryPresentation(
            listOf(measurement("only", "2026-03-20T10:00:00Z")),
            ChartDateRange(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31)),
            ZoneOffset.UTC,
            Locale.US,
            birthDate = exactBirthDate,
        )

        val row = (content as PetHistoryContent.Single).measurement
        assertEquals(petAgeGroup(exactBirthDate, LocalDate.of(2026, 3, 20)), row.ageGroup)
        assertNull(PetHistoryMeasurementUi("id", 0, "", 1.0, "").ageGroup)
    }

    private fun groupKey(unit: String, minimum: Long, maximum: Long): String = "age:$unit:$minimum:$maximum"

    private fun measurement(id: String, instant: String): PetMeasurement = PetMeasurement(
        id = id,
        petId = petId,
        measuredAt = Instant.parse(instant),
        firstWeightKg = 70.0,
        secondWeightKg = 74.0,
    )
}
