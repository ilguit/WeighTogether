package com.palixander.weightogether.domain

const val MEASUREMENT_COMMENT_MAX_LENGTH: Int = 200

private val COMMENT_WHITESPACE = Regex("[\\s\\p{Z}]+")

/**
 * Trims the comment and collapses any whitespace run into a single space.
 * An absent or blank comment is represented as null.
 */
fun normalizeMeasurementComment(raw: String?): String? {
    if (raw == null) return null
    return raw.replace(COMMENT_WHITESPACE, " ").trim().ifEmpty { null }
}

/** Null is allowed; otherwise the normalized comment must fit [MEASUREMENT_COMMENT_MAX_LENGTH]. */
fun isValidMeasurementComment(raw: String?): Boolean {
    val normalized = normalizeMeasurementComment(raw) ?: return true
    return normalized.length <= MEASUREMENT_COMMENT_MAX_LENGTH
}
