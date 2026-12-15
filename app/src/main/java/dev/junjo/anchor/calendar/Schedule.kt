package dev.junjo.anchor.calendar

import dev.junjo.anchor.data.Reminder
import dev.junjo.anchor.reminders.Reminders
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Read-only event pulled locally from Android's `CalendarContract.Instances` (zero internet). */
data class DeviceEvent(
    val externalKey: String,
    val calendarId: Long,
    val calendarName: String,
    val title: String,
    val date: LocalDate,
    val startAt: Long,
    val endAt: Long,
    val allDay: Boolean,
    val color: Int? = null,
)

enum class ScheduleKind { EVENT, DEVICE_EVENT, REMINDER_ONCE, ROUTINE, ADVANCE_HEADSUP }

/** One unified timeline row projected from Anchor events, Android Calendar, and Reminders. */
data class ScheduleItem(
    val id: String,
    val title: String,
    val kind: ScheduleKind,
    val date: LocalDate,
    val startAt: Long? = null,
    val endAt: Long? = null,
    val allDay: Boolean = false,
    val subtitle: String? = null,
    val sourceEventId: String? = null,
    val sourceReminderId: String? = null,
    val externalKey: String? = null,
    val alarm: Boolean = false,
) {
    /** Effective end time for dropping finished items off the Today widget (defaults to +30 min for point events). */
    fun effectiveEndAt(): Long? = when {
        allDay -> null
        endAt != null && startAt != null && endAt > startAt -> endAt
        startAt != null -> startAt + 30 * 60_000L
        else -> null
    }
}

/** An unblocked free-time window between timed items on a day (counters ADHD time optimism). */
data class FreeGap(val startAt: Long, val endAt: Long) {
    val durationMinutes: Int get() = ((endAt - startAt).coerceAtLeast(0L) / 60_000L).toInt()
}

data class DaySchedule(
    val date: LocalDate,
    val items: List<ScheduleItem>,
    val gaps: List<FreeGap>,
    val horizonHeadsUps: List<ScheduleItem> = emptyList(),
)

/** One scheduled alert instant computed from an event's [AdvanceAlert] presets. */
data class PlannedEventAlert(
    val id: String,
    val title: String,
    val alert: AdvanceAlert,
    val triggerAt: Long,
    val eventDate: LocalDate,
    val eventStartAt: Long?,
    val allDay: Boolean,
    val alarm: Boolean,
    val addAsGoal: Boolean,
    /** Explicit non-panic phrasing, e.g. "In 2 days (Thu 09:30)" or "Today 09:30". */
    val whenPhrase: String,
)

/** Verification result from checking Android's `AlarmManager.getNextAlarmClock()` against tomorrow's first event. */
sealed class WakeAlarmStatus {
    data class SetBefore(val triggerMs: Long) : WakeAlarmStatus()
    /** An Anchor-owned `setAlarmClock` alarm/timer is sooner, masking Android's single next-alarm slot. */
    data class MaskedByAnchor(val anchorTriggerMs: Long) : WakeAlarmStatus()
    data class MissingOrLate(val suggestedHour: Int, val suggestedMinute: Int) : WakeAlarmStatus()
}

/**
 * Pure, JVM-testable unified Schedule projection feeding Home (`Today`), `ScheduleScreen` (`Agenda`),
 * Evening `Tomorrow` briefing, and the `Today → To-Dos` Glance widget.
 */
object Schedule {
    const val MINUTE = 60_000L
    const val IMMINENT_WINDOW_MS = 90 * MINUTE
    const val MIN_FREE_GAP_MINUTES = 30
    const val ADVANCE_HOUR = 10
    const val WAKE_WINDOW_START_HOUR = 3
    private const val OWN_ALARM_TOLERANCE_MS = 5_000L

    private val DAY_FMT = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val SHORT_TIME = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)

    /** True when [event] has an occurrence on [date] (clamping monthly day 31 & Feb 29 cleanly). */
    fun occursOn(event: CalendarEvent, date: LocalDate): Boolean {
        if (event.deleted) return false
        val anchor = event.localDate
        if (date.isBefore(anchor)) return false
        return when (event.repeat) {
            EventRepeat.NONE -> date == anchor
            EventRepeat.DAILY -> true
            EventRepeat.WEEKLY -> date.dayOfWeek == anchor.dayOfWeek
            EventRepeat.MONTHLY -> {
                val targetDay = anchor.dayOfMonth.coerceAtMost(YearMonth.from(date).lengthOfMonth())
                date.dayOfMonth == targetDay
            }
            EventRepeat.YEARLY -> {
                if (date.month != anchor.month) false
                else date.dayOfMonth == anchor.dayOfMonth.coerceAtMost(YearMonth.from(date).lengthOfMonth())
            }
        }
    }

    /**
     * Projects one day's unified timeline.
     * Anti-noise rule: [includeRoutines] defaults to true ONLY for `Today` and `Tomorrow`,
     * so future days (`> Tomorrow`) never drown real appointments in daily routine wallpaper.
     */
    fun forDay(
        date: LocalDate,
        today: LocalDate,
        localEvents: List<CalendarEvent>,
        deviceEvents: List<DeviceEvent>,
        reminders: List<Reminder>,
        zone: ZoneId,
        nowMs: Long,
        includeRoutines: Boolean = !date.isAfter(today.plusDays(1)),
    ): DaySchedule {
        val dayStart = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val items = mutableListOf<ScheduleItem>()

        // 1. Local Anchor events
        localEvents.forEach { e ->
            if (!occursOn(e, date)) return@forEach
            val sAt = e.startAt(date, zone)
            val eAt = e.endAt(date, zone)
            items += ScheduleItem(
                id = "ev-${e.id}-$date",
                title = e.title,
                kind = ScheduleKind.EVENT,
                date = date,
                startAt = sAt,
                endAt = eAt,
                allDay = e.isAllDay,
                subtitle = buildList {
                    if (e.repeat != EventRepeat.NONE) add(e.repeat.label)
                    if (!e.notes.isNullOrBlank()) add(e.notes)
                }.joinToString(" · ").takeIf { it.isNotEmpty() },
                sourceEventId = e.id,
                alarm = e.alarm,
            )
        }

        // 2. Offline Android CalendarContract instances
        deviceEvents.forEach { d ->
            if (d.date != date) return@forEach
            items += ScheduleItem(
                id = "dev-${d.externalKey}",
                title = d.title,
                kind = ScheduleKind.DEVICE_EVENT,
                date = date,
                startAt = if (d.allDay) null else d.startAt,
                endAt = if (d.allDay) null else d.endAt.takeIf { it > d.startAt },
                allDay = d.allDay,
                subtitle = d.calendarName.takeIf { it.isNotBlank() },
                externalKey = d.externalKey,
            )
        }

        // 3. One-off reminders due on [date]
        reminders.forEach { r ->
            if (r.deleted || !r.enabled || !r.once) return@forEach
            if (r.startAt < dayStart || r.startAt >= dayEnd) return@forEach
            if (date == today && r.startAt <= nowMs) return@forEach
            items += ScheduleItem(
                id = "rem-once-${r.id}",
                title = r.text,
                kind = ScheduleKind.REMINDER_ONCE,
                date = date,
                startAt = r.startAt,
                allDay = false,
                subtitle = "Reminder",
                sourceReminderId = r.id,
                alarm = r.alarm,
            )
        }

        // 4. Scheduled routines (ONLY Today & Tomorrow to prevent future-day wallpaper flooding)
        if (includeRoutines) {
            val probeStart = if (date == today) Instant.ofEpochMilli(nowMs).atZone(zone) else date.atStartOfDay(zone).minusSeconds(1)
            reminders.forEach { r ->
                if (r.deleted || !r.enabled || r.once || r.onDemand) return@forEach
                val nextAt = Reminders.next(r, probeStart) ?: return@forEach
                if (nextAt < dayStart || nextAt >= dayEnd) return@forEach
                items += ScheduleItem(
                    id = "rem-rot-${r.id}-$nextAt",
                    title = r.text,
                    kind = ScheduleKind.ROUTINE,
                    date = date,
                    startAt = nextAt,
                    allDay = false,
                    subtitle = r.daysText,
                    sourceReminderId = r.id,
                    alarm = r.alarm,
                )
            }
        }

        val sorted = items.sortedWith(
            compareBy<ScheduleItem> { !it.allDay }
                .thenBy { it.startAt ?: Long.MIN_VALUE }
                .thenBy { it.title.lowercase(Locale.ROOT) },
        )
        val gaps = computeFreeGaps(sorted, date, today, nowMs, zone)
        val headsUps = if (date == today) horizonHeadsUps(today, localEvents, deviceEvents, zone) else emptyList()
        return DaySchedule(date = date, items = sorted, gaps = gaps, horizonHeadsUps = headsUps)
    }

    /** Computes unblocked free-time windows (`>= 30 min`) inside `08:00..22:00` between timed events. */
    fun computeFreeGaps(
        items: List<ScheduleItem>,
        date: LocalDate,
        today: LocalDate,
        nowMs: Long,
        zone: ZoneId,
    ): List<FreeGap> {
        val timed = items.filter { !it.allDay && it.startAt != null && it.kind != ScheduleKind.ROUTINE }
        if (timed.isEmpty()) return emptyList()
        val wakingStart = date.atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        val wakingEnd = date.atTime(22, 0).atZone(zone).toInstant().toEpochMilli()
        var cursor = if (date == today) maxOf(wakingStart, nowMs) else wakingStart
        if (cursor >= wakingEnd) return emptyList()

        val intervals = timed.map { item ->
            val s = item.startAt!!
            val e = item.effectiveEndAt() ?: (s + 30 * MINUTE)
            s to maxOf(e, s + 15 * MINUTE)
        }.sortedBy { it.first }

        val gaps = mutableListOf<FreeGap>()
        for ((start, end) in intervals) {
            if (start > cursor && start <= wakingEnd) {
                val gapEnd = minOf(start, wakingEnd)
                if ((gapEnd - cursor) >= MIN_FREE_GAP_MINUTES * MINUTE) {
                    gaps += FreeGap(cursor, gapEnd)
                }
            }
            if (end > cursor) cursor = end
            if (cursor >= wakingEnd) break
        }
        if (wakingEnd - cursor >= MIN_FREE_GAP_MINUTES * MINUTE) {
            gaps += FreeGap(cursor, wakingEnd)
        }
        return gaps
    }

    /**
     * Upcoming horizon heads-ups (`1..7` days ahead) shown quietly below active To-dos so future
     * appointments never blindside you without cluttering "things to do shortly".
     */
    fun horizonHeadsUps(
        today: LocalDate,
        localEvents: List<CalendarEvent>,
        deviceEvents: List<DeviceEvent>,
        zone: ZoneId,
        horizonDays: Int = 7,
    ): List<ScheduleItem> {
        val out = mutableListOf<ScheduleItem>()
        for (offset in 1..horizonDays) {
            val d = today.plusDays(offset.toLong())
            localEvents.forEach { e ->
                if (!occursOn(e, d)) return@forEach
                val show = offset <= 2 ||
                    (offset == 7 && AdvanceAlert.ONE_WEEK in e.alerts) ||
                    (offset <= 3 && AdvanceAlert.TWO_DAYS in e.alerts) ||
                    e.repeat == EventRepeat.NONE
                if (!show) return@forEach
                val sAt = e.startAt(d, zone)
                out += ScheduleItem(
                    id = "hor-ev-${e.id}-$d",
                    title = e.title,
                    kind = ScheduleKind.ADVANCE_HEADSUP,
                    date = d,
                    startAt = sAt,
                    allDay = e.isAllDay,
                    subtitle = horizonLabel(offset, d, sAt, zone),
                    sourceEventId = e.id,
                )
            }
            deviceEvents.forEach { dev ->
                if (dev.date != d) return@forEach
                out += ScheduleItem(
                    id = "hor-dev-${dev.externalKey}",
                    title = dev.title,
                    kind = ScheduleKind.ADVANCE_HEADSUP,
                    date = d,
                    startAt = if (dev.allDay) null else dev.startAt,
                    allDay = dev.allDay,
                    subtitle = horizonLabel(offset, d, if (dev.allDay) null else dev.startAt, zone),
                    externalKey = dev.externalKey,
                )
            }
        }
        return out.sortedWith(compareBy<ScheduleItem> { it.date }.thenBy { it.startAt ?: Long.MIN_VALUE })
    }

    /** Returns the soonest live or upcoming timed item within [windowMs] (default 90 min) for Home's top Soon strip. */
    fun imminentItem(todaySchedule: DaySchedule, nowMs: Long, windowMs: Long = IMMINENT_WINDOW_MS): ScheduleItem? {
        return todaySchedule.items
            .filter { !it.allDay && it.startAt != null && it.kind != ScheduleKind.ROUTINE }
            .firstOrNull { item ->
                val start = item.startAt!!
                val end = item.effectiveEndAt() ?: (start + 30 * MINUTE)
                nowMs < end && start <= nowMs + windowMs
            }
    }

    /** Remaining items left on [todaySchedule] (dropping finished timed items so the widget stays clean). */
    fun remainingToday(todaySchedule: DaySchedule, nowMs: Long): List<ScheduleItem> =
        todaySchedule.items.filter { item ->
            if (item.allDay) true
            else {
                val end = item.effectiveEndAt() ?: return@filter true
                nowMs < end
            }
        }

    /** Earliest timed calendar event on a day (one-off reminders & routines never hijack Tomorrow's wake-alarm target). */
    fun earliestTimedItem(schedule: DaySchedule): ScheduleItem? =
        schedule.items
            .filter { !it.allDay && it.startAt != null && (it.kind == ScheduleKind.EVENT || it.kind == ScheduleKind.DEVICE_EVENT) }
            .minByOrNull { it.startAt!! }

    /** Computes upcoming advance alert instants for a local [CalendarEvent], firing date-level offsets at 10:00 AM. */
    fun computeAlertInstants(
        event: CalendarEvent,
        fromDate: LocalDate,
        horizonDays: Int,
        morningHour: Int,
        morningMinute: Int,
        zone: ZoneId,
        nowMs: Long,
    ): List<PlannedEventAlert> {
        if (event.deleted || event.alerts.isEmpty()) return emptyList()
        val out = mutableListOf<PlannedEventAlert>()
        for (offset in 0..horizonDays) {
            val d = fromDate.plusDays(offset.toLong())
            if (!occursOn(event, d)) continue
            val eventStart = event.startAt(d, zone)
            for (alert in event.alerts) {
                if (alert.requiresTimed && event.isAllDay) continue
                val trigger = alertTriggerTime(alert, d, eventStart, morningHour, morningMinute, zone) ?: continue
                if (trigger <= nowMs) continue
                out += PlannedEventAlert(
                    id = "${event.id}|$d|${alert.name}",
                    title = event.title,
                    alert = alert,
                    triggerAt = trigger,
                    eventDate = d,
                    eventStartAt = eventStart,
                    allDay = event.isAllDay,
                    alarm = event.alarm && !alert.isAdvanceDay,
                    addAsGoal = event.addAsGoal && !alert.isAdvanceDay,
                    whenPhrase = alertWhenPhrase(alert, d, eventStart, zone),
                )
            }
            if (event.repeat == EventRepeat.NONE) break
        }
        return out.sortedBy { it.triggerAt }
    }

    /** Computes upcoming alert instants for locally attached presets on a read-only Android Calendar event. */
    fun computeExternalAlertInstants(
        override: ExternalEventAlerts,
        morningHour: Int,
        morningMinute: Int,
        zone: ZoneId,
        nowMs: Long,
    ): List<PlannedEventAlert> {
        if (override.alerts.isEmpty()) return emptyList()
        val d = runCatching { LocalDate.parse(override.eventDate) }.getOrNull() ?: return emptyList()
        val eventStart = if (override.allDay) null else override.startAt
        return override.alerts.mapNotNull { alert ->
            if (alert.requiresTimed && override.allDay) return@mapNotNull null
            val trigger = alertTriggerTime(alert, d, eventStart, morningHour, morningMinute, zone) ?: return@mapNotNull null
            if (trigger <= nowMs) return@mapNotNull null
            PlannedEventAlert(
                id = "ext|${override.key}|${alert.name}",
                title = override.title,
                alert = alert,
                triggerAt = trigger,
                eventDate = d,
                eventStartAt = eventStart,
                allDay = override.allDay,
                alarm = override.alarm && !alert.isAdvanceDay,
                addAsGoal = override.addAsGoal && !alert.isAdvanceDay,
                whenPhrase = alertWhenPhrase(alert, d, eventStart, zone),
            )
        }.sortedBy { it.triggerAt }
    }

    /**
     * Generalizes `DayRollover`: returns the soonest future boundary among today's event starts/ends,
     * the evening Tomorrow transition, and midnight + 5s — for ONE non-waking `AlarmManager.RTC` alarm.
     */
    fun nextWidgetBoundary(
        todaySchedule: DaySchedule,
        eveningAtMs: Long,
        nextMidnightMs: Long,
        nowMs: Long,
    ): Long {
        val candidates = mutableListOf(nextMidnightMs)
        if (eveningAtMs > nowMs) candidates += eveningAtMs
        todaySchedule.items.forEach { item ->
            item.startAt?.takeIf { it > nowMs }?.let { candidates += it }
            item.effectiveEndAt()?.takeIf { it > nowMs }?.let { candidates += it }
        }
        return candidates.minOrNull() ?: nextMidnightMs
    }

    /**
     * Verifies whether Android's next system alarm clock covers tomorrow's earliest event.
     * Guards against:
     * 1. Tonight's alarms (`triggerMs < tomorrow 03:00`).
     * 2. Anchor's own `setAlarmClock` timers/reminders (`creatorPackage == ownPackage` or `±5s` match).
     * 3. Alarms set AFTER the earliest event.
     */
    fun verifyWakeAlarm(
        nextAlarmTriggerMs: Long?,
        creatorPackage: String?,
        ownPackage: String,
        ownAlarmTimesMs: Collection<Long>,
        tomorrowDate: LocalDate,
        earliestEventStartAt: Long,
        zone: ZoneId,
    ): WakeAlarmStatus {
        val windowStart = tomorrowDate.atTime(WAKE_WINDOW_START_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
        val isOwnAlarm = nextAlarmTriggerMs != null && (
            creatorPackage == ownPackage ||
                ownAlarmTimesMs.any { kotlin.math.abs(it - nextAlarmTriggerMs) <= OWN_ALARM_TOLERANCE_MS }
            )
        if (nextAlarmTriggerMs != null && isOwnAlarm && nextAlarmTriggerMs <= earliestEventStartAt) {
            return WakeAlarmStatus.MaskedByAnchor(nextAlarmTriggerMs)
        }
        if (nextAlarmTriggerMs != null && !isOwnAlarm && nextAlarmTriggerMs in windowStart..earliestEventStartAt) {
            return WakeAlarmStatus.SetBefore(nextAlarmTriggerMs)
        }
        val eventZdt = Instant.ofEpochMilli(earliestEventStartAt).atZone(zone)
        val suggested = eventZdt.toLocalTime().minusHours(1).let { t ->
            when {
                t.isBefore(LocalTime.of(5, 0)) -> LocalTime.of(5, 0)
                t.isAfter(eventZdt.toLocalTime()) -> LocalTime.of(6, 0)
                else -> t
            }
        }
        return WakeAlarmStatus.MissingOrLate(suggested.hour, suggested.minute)
    }

    /** First pending reminder for this occurrence, including alerts on earlier dates. */
    internal fun firstAlertOnDate(
        alerts: Collection<AdvanceAlert>,
        date: LocalDate,
        startAt: Long?,
        morningMinutes: Int,
        zone: ZoneId,
        now: Long,
    ): Long? = alerts.mapNotNull {
        alertTriggerTime(it, date, startAt, morningMinutes / 60, morningMinutes % 60, zone)
    }.filter { it > now }.minOrNull()

    private fun alertTriggerTime(
        alert: AdvanceAlert,
        eventDate: LocalDate,
        eventStartAt: Long?,
        morningHour: Int,
        morningMinute: Int,
        zone: ZoneId,
    ): Long? = when (alert) {
        AdvanceAlert.ONE_WEEK -> eventDate.minusDays(7).atTime(ADVANCE_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
        AdvanceAlert.TWO_DAYS -> eventDate.minusDays(2).atTime(ADVANCE_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
        AdvanceAlert.DAY_BEFORE_10AM -> eventDate.minusDays(1).atTime(ADVANCE_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
        AdvanceAlert.MORNING_OF -> {
            val morning = eventDate.atTime(morningHour, morningMinute).atZone(zone).toInstant().toEpochMilli()
            if (eventStartAt != null && eventStartAt < morning) (eventStartAt - 30 * MINUTE) else morning
        }
        AdvanceAlert.THIRTY_MIN -> eventStartAt?.minus(30 * MINUTE)
        AdvanceAlert.AT_START -> eventStartAt
    }

    private fun alertWhenPhrase(alert: AdvanceAlert, date: LocalDate, eventStartAt: Long?, zone: ZoneId): String {
        val timePart = eventStartAt?.let {
            " " + Instant.ofEpochMilli(it).atZone(zone).toLocalTime().format(SHORT_TIME)
        }.orEmpty()
        val dayStr = date.format(DAY_FMT)
        return when (alert) {
            AdvanceAlert.ONE_WEEK -> "In 1 week ($dayStr$timePart)"
            AdvanceAlert.TWO_DAYS -> "In 2 days ($dayStr$timePart)"
            AdvanceAlert.DAY_BEFORE_10AM -> "Tomorrow ($dayStr$timePart)"
            AdvanceAlert.MORNING_OF -> if (timePart.isNotEmpty()) "Today$timePart" else "Today"
            AdvanceAlert.THIRTY_MIN -> "In 30 min$timePart"
            AdvanceAlert.AT_START -> "Now$timePart"
        }
    }

    private fun horizonLabel(daysAhead: Int, date: LocalDate, startAt: Long?, zone: ZoneId): String {
        val timePart = startAt?.let {
            " · " + Instant.ofEpochMilli(it).atZone(zone).toLocalTime().format(SHORT_TIME)
        }.orEmpty()
        val prefix = when (daysAhead) {
            1 -> "Tomorrow"
            else -> "In $daysAhead days · ${date.format(DateTimeFormatter.ofPattern("EEE d", Locale.ENGLISH))}"
        }
        return "$prefix$timePart"
    }

    /** Formats a [FreeGap] cleanly as e.g. "2h 15m free · 14:00–16:15". */
    fun formatGap(gap: FreeGap, zone: ZoneId): String {
        val mins = gap.durationMinutes
        val h = mins / 60
        val m = mins % 60
        val dur = when {
            h == 0 -> "${m}m"
            m == 0 -> "${h}h"
            else -> "${h}h ${m}m"
        }
        val s = Instant.ofEpochMilli(gap.startAt).atZone(zone).toLocalTime().format(SHORT_TIME)
        val e = Instant.ofEpochMilli(gap.endAt).atZone(zone).toLocalTime().format(SHORT_TIME)
        return "$dur free · $s–$e"
    }

    /** Days remaining until a future date (used by UI helpers). */
    fun daysBetween(from: LocalDate, to: LocalDate): Long = ChronoUnit.DAYS.between(from, to)
}
