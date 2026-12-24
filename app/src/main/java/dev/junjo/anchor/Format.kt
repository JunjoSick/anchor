package dev.junjo.anchor

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Canonical 24-hour wall-clock formatter used across the entire app (e.g. 08:00, 14:35, 01:00). */
val CLOCK_24H: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

/** 25:00, or 1:05:00 past an hour. Rounds up so a timer never shows 0:00 while still running. */
fun formatDuration(ms: Long): String {
    val total = (ms.coerceAtLeast(0) + 999) / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.ROOT, "%d:%02d", m, s)
}

/** A 24-hour wall-clock time, like 08:00 or 14:35. */
fun clockTime(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    Instant.ofEpochMilli(epochMs).atZone(zone).toLocalTime().format(CLOCK_24H)

/** Formats a [LocalTime] in 24-hour `HH:mm` format. */
fun clockTime(time: LocalTime): String = time.format(CLOCK_24H)

/** Formats an hour (`0..23`) and minute (`0..59`) in 24-hour `HH:mm` format. */
fun clockTime(hour: Int, minute: Int): String =
    LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59)).format(CLOCK_24H)

/** Formats minutes since midnight (`0..1439`) in 24-hour `HH:mm` format. */
fun clockTimeMinutes(totalMinutes: Int): String {
    val clamped = totalMinutes.coerceIn(0, 23 * 60 + 59)
    return clockTime(clamped / 60, clamped % 60)
}

fun minutesText(ms: Long): String = durationText(((ms + 30_000) / 60_000).toInt())

/** 45 min, 1 h, 1 h 20 min. */
fun durationText(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h == 0 -> "$m min"
        m == 0 -> "$h h"
        else -> "$h h $m min"
    }
}
