package com.androidmocks.model

/** Editable seconds, resolved without rounding the persisted microsecond time.
 * Accept the two common decimal-keyboard separators, never grouping or exponents. */
object MotionSeconds {
    private const val SECOND = 1_000_000L
    private val accepted = Regex("(?:[0-9]{1,3}(?:[.,][0-9]{1,6})?|[.,][0-9]{1,6})")

    fun parse(text: String): Long? {
        val input = text.trim()
        if (input.length > 10 || !accepted.matches(input)) return null
        val parts = input.split('.',',')
        val whole = parts.first().ifEmpty { "0" }.toInt()
        val fraction = parts.getOrNull(1)?.padEnd(6,'0')?.toInt() ?: 0
        return (whole*SECOND+fraction).takeIf { it <= MotionTimeline.MAX_DURATION_US }
    }

    fun format(timeUs: Long): String {
        require(timeUs in 0..MotionTimeline.MAX_DURATION_US)
        val remainder = timeUs%SECOND
        return if (remainder == 0L) (timeUs/SECOND).toString()
        else "${timeUs/SECOND}.${remainder.toString().padStart(6,'0').trimEnd('0')}"
    }
}
