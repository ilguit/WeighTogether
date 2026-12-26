package com.palixander.weightogether.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeasurementCommentTest {
    @Test
    fun normalizesWhitespaceRunsAndBlankComments() {
        assertNull(normalizeMeasurementComment(null))
        assertNull(normalizeMeasurementComment(""))
        assertNull(normalizeMeasurementComment(" \t\n\r "))
        assertEquals("Вечером после зала", normalizeMeasurementComment("  Вечером\n\tпосле   зала  "))
        assertEquals("a b c", normalizeMeasurementComment("a\u00A0b\u2003c"))
    }

    @Test
    fun validatesLengthAfterNormalization() {
        assertTrue(isValidMeasurementComment(null))
        assertTrue(isValidMeasurementComment("   "))
        assertTrue(isValidMeasurementComment("x".repeat(MEASUREMENT_COMMENT_MAX_LENGTH)))
        assertFalse(isValidMeasurementComment("x".repeat(MEASUREMENT_COMMENT_MAX_LENGTH + 1)))
        assertTrue(
            isValidMeasurementComment("  " + "x".repeat(MEASUREMENT_COMMENT_MAX_LENGTH) + "  "),
        )
        assertFalse(isValidMeasurementComment("x".repeat(MEASUREMENT_COMMENT_MAX_LENGTH) + " y"))
    }
}
