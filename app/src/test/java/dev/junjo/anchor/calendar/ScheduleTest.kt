package dev.junjo.anchor.calendar

import dev.junjo.anchor.TestClocks.ROME
import dev.junjo.anchor.TestClocks.at
import dev.junjo.anchor.data.Reminder
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ScheduleTest {
    private fun ms(iso: String) = at(ROME, iso).toInstant().toEpochMilli()

    private fun event(
        id: String = "e1",
        title: String = "Dentist",
        date: String = "2026-12-03",
        startMinute: Int? = 9 * 60 + 30,
        endMinute: Int? = 10 * 60 + 30,
        repeat: EventRepeat = EventRepeat.NONE,
        alerts: Set<AdvanceAlert> = setOf(
            AdvanceAlert.ONE_WEEK,
            AdvanceAlert.TWO_DAYS,
            AdvanceAlert.DAY_BEFORE_10AM,
            AdvanceAlert.MORNING_OF,
            AdvanceAlert.THIRTY_MIN,
            AdvanceAlert.AT_START,
        ),
    ) = CalendarEvent(
        id = id,
        title = title,
        date = date,
        startMinute = startMinute,
        endMinute = endMinute,
        repeat = repeat,
        alerts = alerts,
        createdAt = 1,
        updatedAt = 2,
    )

    @Test fun editorPreviewSkipsElapsedAlertsAndMatchesTheFirstScheduledTrigger() {
        val early = event(startMinute = 7 * 60, endMinute = null)
        val date = early.localDate
        val now = ms("2026-12-03T06:00")
        val first = Schedule.firstAlertOnDate(early.alerts, date, early.startAt(date, ROME), 8 * 60, ROME, now)
        assertEquals(ms("2026-12-03T06:30"), first)
        assertEquals(Schedule.computeAlertInstants(early, date, 0, 8, 0, ROME, now).first().triggerAt, first)
        assertNull(Schedule.firstAlertOnDate(early.alerts, date, early.startAt(date, ROME), 8 * 60, ROME, ms("2026-12-03T07:00")))
    }

    @Test fun allDayPreviewUsesBriefingTimeAndIgnoresTimedAlerts() {
        val date = LocalDate.of(2026, 12, 3)
        val now = ms("2026-12-03T07:00")
        assertNull(Schedule.firstAlertOnDate(listOf(AdvanceAlert.AT_START), date, null, 495, ROME, now))
        assertEquals(ms("2026-12-03T08:15"), Schedule.firstAlertOnDate(AdvanceAlert.entries, date, null, 495, ROME, now))
    }

    @Test fun recurrenceHandlesMonthEndAndLeapYears() {
        val monthly = event(date = "2026-01-31", repeat = EventRepeat.MONTHLY)
        assertTrue(Schedule.occursOn(monthly, LocalDate.of(2026, 1, 31)))
        assertTrue(Schedule.occursOn(monthly, LocalDate.of(2026, 2, 28)))
        assertTrue(Schedule.occursOn(monthly, LocalDate.of(2026, 4, 30)))
        assertFalse(Schedule.occursOn(monthly, LocalDate.of(2026, 4, 29)))

        val leapBirthday = event(date = "2024-02-29", repeat = EventRepeat.YEARLY)
        assertTrue(Schedule.occursOn(leapBirthday, LocalDate.of(2025, 2, 28)))
        assertTrue(Schedule.occursOn(leapBirthday, LocalDate.of(2028, 2, 29)))
        assertFalse(Schedule.occursOn(leapBirthday, LocalDate.of(2028, 2, 28)))
    }

    @Test fun agendaExcludesDailyRoutinesPastTomorrowToPreventWallpaperFlooding() {
        val today = LocalDate.of(2026, 11, 28)
        val nowMs = ms("2026-11-28T07:00")
        val routine = Reminder("r1", "Take meds", 8, 0, Reminder.ALL_DAYS, createdAt = 1, updatedAt = 1)
        val futureEvent = event(id = "e1", title = "Dentist", date = "2026-11-30")

        val todaySched = Schedule.forDay(today, today, listOf(futureEvent), emptyList(), listOf(routine), ROME, nowMs)
        assertTrue(todaySched.items.any { it.kind == ScheduleKind.ROUTINE && it.title == "Take meds" })

        val tomorrowSched = Schedule.forDay(today.plusDays(1), today, listOf(futureEvent), emptyList(), listOf(routine), ROME, nowMs)
        assertTrue(tomorrowSched.items.any { it.kind == ScheduleKind.ROUTINE && it.title == "Take meds" })

        val dayAfterSched = Schedule.forDay(today.plusDays(2), today, listOf(futureEvent), emptyList(), listOf(routine), ROME, nowMs)
        assertFalse(dayAfterSched.items.any { it.kind == ScheduleKind.ROUTINE })
        assertEquals(listOf("Dentist"), dayAfterSched.items.map { it.title })
    }

    @Test fun freeGapsAndImminentWindowWorkAccurately() {
        val today = LocalDate.of(2026, 11, 28)
        val nowMs = ms("2026-11-28T13:00")
        val events = listOf(
            event("e1", "Lab", date = "2026-11-28", startMinute = 14 * 60, endMinute = 15 * 60),
            event("e2", "Call", date = "2026-11-28", startMinute = 17 * 60, endMinute = 18 * 60),
        )
        val sched = Schedule.forDay(today, today, events, emptyList(), emptyList(), ROME, nowMs, includeRoutines = false)
        // Gaps: 13:00-14:00 (60m), 15:00-17:00 (120m), 18:00-22:00 (240m)
        assertEquals(listOf(60, 120, 240), sched.gaps.map { it.durationMinutes })

        val imminent = Schedule.imminentItem(sched, nowMs)
        assertNotNull(imminent)
        assertEquals("Lab", imminent!!.title)
        assertNull(Schedule.imminentItem(sched, ms("2026-11-28T11:00")))
    }

    @Test fun advanceAlertPresetsFireAt10AmWithNonPanicPhrasingAndClampEarlyMorning() {
        val from = LocalDate.of(2026, 11, 20)
        val nowMs = ms("2026-11-20T09:00")
        val dentist = event(title = "Dentist", date = "2026-12-03", startMinute = 9 * 60 + 30)
        val planned = Schedule.computeAlertInstants(dentist, from, horizonDays = 20, morningHour = 8, morningMinute = 0, zone = ROME, nowMs = nowMs)

        val byType = planned.associateBy { it.alert }
        assertEquals(ms("2026-11-26T10:00"), byType[AdvanceAlert.ONE_WEEK]!!.triggerAt)
        assertEquals(ms("2026-12-01T10:00"), byType[AdvanceAlert.TWO_DAYS]!!.triggerAt)
        assertEquals(ms("2026-12-02T10:00"), byType[AdvanceAlert.DAY_BEFORE_10AM]!!.triggerAt)
        assertEquals(ms("2026-12-03T08:00"), byType[AdvanceAlert.MORNING_OF]!!.triggerAt)
        assertEquals(ms("2026-12-03T09:00"), byType[AdvanceAlert.THIRTY_MIN]!!.triggerAt)
        assertEquals(ms("2026-12-03T09:30"), byType[AdvanceAlert.AT_START]!!.triggerAt)
        assertTrue(byType[AdvanceAlert.TWO_DAYS]!!.whenPhrase.startsWith("In 2 days"))
        assertFalse(byType[AdvanceAlert.TWO_DAYS]!!.addAsGoal)
        assertTrue(byType[AdvanceAlert.MORNING_OF]!!.addAsGoal)

        // An early 07:00 event clamps MORNING_OF (when morning briefing is 08:00) to 06:30!
        val earlyFlight = event(title = "Flight", date = "2026-12-03", startMinute = 7 * 60, alerts = setOf(AdvanceAlert.MORNING_OF))
        val earlyPlanned = Schedule.computeAlertInstants(earlyFlight, from, horizonDays = 20, morningHour = 8, morningMinute = 0, zone = ROME, nowMs = nowMs)
        assertEquals(ms("2026-12-03T06:30"), earlyPlanned.single().triggerAt)
    }

    @Test fun simultaneous10AmAlertsBatchTogetherWithoutDroppingEitherEvent() {
        val from = LocalDate.of(2026, 12, 1)
        val e1 = event(id = "e1", title = "Dentist", date = "2026-12-03", alerts = setOf(AdvanceAlert.DAY_BEFORE_10AM))
        val e2 = event(id = "e2", title = "Flight", date = "2026-12-03", alerts = setOf(AdvanceAlert.DAY_BEFORE_10AM))
        val target = ms("2026-12-02T10:00")
        val all = CalendarAlerts.collectUpcoming(
            events = listOf(e1, e2),
            external = emptyList(),
            today = from,
            horizonDays = 7,
            morningHour = 8,
            morningMinute = 0,
            zone = ROME,
            afterMs = target - 2_001L,
        )
        val batch = CalendarAlerts.dueBatch(all, targetTriggerAt = target, nowMs = target + 25L)
        assertEquals(setOf("Dentist", "Flight"), batch.map { it.title }.toSet())
    }

    @Test fun wakeAlarmVerificationFiltersTonightsAlarmsAndAnchorOwnAlarms() {
        val tomorrow = LocalDate.of(2026, 11, 29)
        val earliest = ms("2026-11-29T08:30")
        val ownPkg = "dev.junjo.anchor"

        // Bug A: tonight's 22:00 alarm MUST NOT satisfy tomorrow's wake check!
        val tonightRes = Schedule.verifyWakeAlarm(
            nextAlarmTriggerMs = ms("2026-11-28T22:00"),
            creatorPackage = "com.google.android.deskclock",
            ownPackage = ownPkg,
            ownAlarmTimesMs = emptyList(),
            tomorrowDate = tomorrow,
            earliestEventStartAt = earliest,
            zone = ROME,
        )
        assertTrue(tonightRes is WakeAlarmStatus.MissingOrLate)
        assertEquals(7, (tonightRes as WakeAlarmStatus.MissingOrLate).suggestedHour)
        assertEquals(30, tonightRes.suggestedMinute)

        // Bug B: Anchor's own alarm sooner than the event masks Android's single nextAlarmClock slot -> neutral MaskedByAnchor!
        val ownAlarmAt = ms("2026-11-29T07:00")
        val ownRes = Schedule.verifyWakeAlarm(
            nextAlarmTriggerMs = ownAlarmAt + 1_000L,
            creatorPackage = null,
            ownPackage = ownPkg,
            ownAlarmTimesMs = listOf(ownAlarmAt),
            tomorrowDate = tomorrow,
            earliestEventStartAt = earliest,
            zone = ROME,
        )
        assertTrue(ownRes is WakeAlarmStatus.MaskedByAnchor)

        // Anchor's own alarm AFTER the earliest event proves no wake alarm exists before the event -> MissingOrLate!
        val ownLate = Schedule.verifyWakeAlarm(
            nextAlarmTriggerMs = ms("2026-11-29T10:00"),
            creatorPackage = ownPkg,
            ownPackage = ownPkg,
            ownAlarmTimesMs = emptyList(),
            tomorrowDate = tomorrow,
            earliestEventStartAt = earliest,
            zone = ROME,
        )
        assertTrue(ownLate is WakeAlarmStatus.MissingOrLate)

        // Valid clock alarm at 07:15 passes!
        val valid = Schedule.verifyWakeAlarm(
            nextAlarmTriggerMs = ms("2026-11-29T07:15"),
            creatorPackage = "com.google.android.deskclock",
            ownPackage = ownPkg,
            ownAlarmTimesMs = emptyList(),
            tomorrowDate = tomorrow,
            earliestEventStartAt = earliest,
            zone = ROME,
        )
        assertEquals(WakeAlarmStatus.SetBefore(ms("2026-11-29T07:15")), valid)

        // Alarm set AFTER earliest event (09:00 > 08:30) fails!
        val late = Schedule.verifyWakeAlarm(
            nextAlarmTriggerMs = ms("2026-11-29T09:00"),
            creatorPackage = "com.google.android.deskclock",
            ownPackage = ownPkg,
            ownAlarmTimesMs = emptyList(),
            tomorrowDate = tomorrow,
            earliestEventStartAt = earliest,
            zone = ROME,
        )
        assertTrue(late is WakeAlarmStatus.MissingOrLate)
    }

    @Test fun nextWidgetBoundaryPicksSoonestEventOrEveningOrMidnight() {
        val today = LocalDate.of(2026, 11, 28)
        val nowMs = ms("2026-11-28T13:00")
        val sched = Schedule.forDay(
            today,
            today,
            listOf(event("e1", "Lab", date = "2026-11-28", startMinute = 14 * 60, endMinute = 15 * 60)),
            emptyList(),
            emptyList(),
            ROME,
            nowMs,
            includeRoutines = false,
        )
        val evening = ms("2026-11-28T21:00")
        val midnight = ms("2026-11-29T00:00") + 5_000L

        assertEquals(ms("2026-11-28T14:00"), Schedule.nextWidgetBoundary(sched, evening, midnight, nowMs))
        assertEquals(ms("2026-11-28T15:00"), Schedule.nextWidgetBoundary(sched, evening, midnight, ms("2026-11-28T14:15")))
        assertEquals(evening, Schedule.nextWidgetBoundary(sched, evening, midnight, ms("2026-11-28T16:00")))
        assertEquals(midnight, Schedule.nextWidgetBoundary(sched, evening, midnight, ms("2026-11-28T21:30")))
    }

    @Test fun eventAndExternalAlertsJsonRoundTrip() {
        val ev = event(repeat = EventRepeat.WEEKLY).copy(notes = "Room 3B", alarm = true)
        assertEquals(ev, CalendarEvent.fromJson(JSONObject(ev.toJson().toString())))

        val ext = ExternalEventAlerts(
            key = "42|2026-12-03",
            title = "Team Sync",
            eventDate = "2026-12-03",
            startAt = ms("2026-12-03T10:00"),
            allDay = false,
            alerts = setOf(AdvanceAlert.DAY_BEFORE_10AM, AdvanceAlert.THIRTY_MIN),
            alarm = true,
            addAsGoal = true,
            updatedAt = 999L,
        )
        assertEquals(ext, ExternalEventAlerts.fromJson(JSONObject(ext.toJson().toString())))
    }

    @Test fun tomorrowEarliestIgnoresOneOffRemindersAndTargetsEventsOnly() {
        val today = LocalDate.of(2026, 12, 6)
        val tomorrow = LocalDate.of(2026, 12, 7)
        val nowMs = ms("2026-12-06T21:00")
        val oneOff930 = Reminder.once("Call bank", ms("2026-12-07T09:30"), alarm = true)
        val event1030 = event(id = "e1", title = "Dentist", date = "2026-12-07", startMinute = 10 * 60 + 30, endMinute = 11 * 60)

        val sched = Schedule.forDay(
            date = tomorrow,
            today = today,
            localEvents = listOf(event1030),
            deviceEvents = emptyList(),
            reminders = listOf(oneOff930),
            zone = ROME,
            nowMs = nowMs,
            includeRoutines = false,
        )
        // Both items appear on tomorrow's timeline, but earliestTimedItem targets the 10:30 event (never the 09:30 one-off).
        assertEquals(2, sched.items.size)
        val earliest = Schedule.earliestTimedItem(sched)
        assertNotNull(earliest)
        assertEquals("Dentist", earliest!!.title)
        assertEquals(ms("2026-12-07T10:30"), earliest.startAt)

        // If tomorrow ONLY has a one-off reminder and no events, Tomorrow evening wake-alarm check stays quiet.
        val onlyReminder = Schedule.forDay(
            date = tomorrow,
            today = today,
            localEvents = emptyList(),
            deviceEvents = emptyList(),
            reminders = listOf(oneOff930),
            zone = ROME,
            nowMs = nowMs,
            includeRoutines = false,
        )
        assertNull(Schedule.earliestTimedItem(onlyReminder))
    }

    @Test fun overnightEventEndTimeCrossesMidnightCleanly() {
        val dinner = CalendarEvent.new(
            title = "Dinner",
            date = LocalDate.of(2026, 12, 3),
            startMinute = 22 * 60,
            endMinute = 1 * 60,
        )
        assertTrue(dinner.endsNextDay)
        assertEquals(60, dinner.endMinute)
        assertEquals(ms("2026-12-03T22:00"), dinner.startAt(dinner.localDate, ROME))
        assertEquals(ms("2026-12-04T01:00"), dinner.endAt(dinner.localDate, ROME))
        assertEquals(dinner, CalendarEvent.fromJson(JSONObject(dinner.toJson().toString())))

        // Same start and end minute is rejected (nulled out).
        val zeroLen = CalendarEvent.new("Zero", LocalDate.of(2026, 12, 3), startMinute = 22 * 60, endMinute = 22 * 60)
        assertNull(zeroLen.endMinute)
        assertFalse(zeroLen.endsNextDay)

        // Still active at 23:30 on start date in remainingToday!
        val sched = Schedule.forDay(
            date = dinner.localDate,
            today = dinner.localDate,
            localEvents = listOf(dinner),
            deviceEvents = emptyList(),
            reminders = emptyList(),
            zone = ROME,
            nowMs = ms("2026-12-03T23:30"),
            includeRoutines = false,
        )
        assertEquals(1, Schedule.remainingToday(sched, ms("2026-12-03T23:30")).size)
        assertEquals(ms("2026-12-04T01:00"), sched.items.single().effectiveEndAt())
    }

    @Test fun clockFormatUses24HourEverywhere() {
        assertEquals("08:05", dev.junjo.anchor.clockTime(ms("2026-12-03T08:05"), ROME))
        assertEquals("22:00", dev.junjo.anchor.clockTime(ms("2026-12-03T22:00"), ROME))
        assertEquals("01:00", dev.junjo.anchor.clockTime(ms("2026-12-04T01:00"), ROME))
        assertEquals("09:05", Reminder("r", "Meds", 9, 5, Reminder.ALL_DAYS, createdAt = 1, updatedAt = 1).timeText)
        assertEquals("21:30", dev.junjo.anchor.clockTimeMinutes(21 * 60 + 30))
        val gap = FreeGap(ms("2026-12-03T14:00"), ms("2026-12-03T16:15"))
        assertEquals("2h 15m free · 14:00–16:15", Schedule.formatGap(gap, ROME))
    }

    @Test fun briefingsHandleEarlyAlarmJitterWithoutDroppingOrLooping() {
        val target2100 = ms("2026-12-03T21:00")
        // Delivered 30 s early by AlarmManager: still accepted as due!
        assertTrue(Briefings.isDueAt(ms("2026-12-03T20:59:30"), target2100))
        // More than 1 minute early: not yet due.
        assertFalse(Briefings.isDueAt(ms("2026-12-03T20:58:00"), target2100))

        // Rescheduling from the receiver with minLeadSeconds=120 jumps cleanly to tomorrow 21:00.
        val earlyNow = at(ROME, "2026-12-03T20:59:30")
        assertEquals(
            ms("2026-12-04T21:00"),
            Briefings.nextDailyRun(21 * 60, now = earlyNow, minLeadSeconds = 120L),
        )
        // Scheduling from Settings at 18:00 still targets today 21:00.
        val afternoon = at(ROME, "2026-12-03T18:00")
        assertEquals(
            ms("2026-12-03T21:00"),
            Briefings.nextDailyRun(21 * 60, now = afternoon, minLeadSeconds = 0L),
        )
    }
}
