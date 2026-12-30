package dev.junjo.anchor.data

import dev.junjo.anchor.TestClocks.ROME
import dev.junjo.anchor.TestClocks.at
import dev.junjo.anchor.reminders.Reminders
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek

class ReminderTest {
    private fun reminder(days: Int) = Reminder("id", "Water", 10, 15, days, createdAt = 1, updatedAt = 2)

    @Test fun isOnMatchesTheMasks() {
        for (day in DayOfWeek.entries) {
            assertTrue(reminder(Reminder.ALL_DAYS).isOn(day))
            assertEquals("$day", day.value <= 5, reminder(Reminder.WEEKDAYS).isOn(day))
            assertEquals("$day", day.value >= 6, reminder(Reminder.WEEKEND).isOn(day))
            assertFalse(reminder(0).isOn(day))
        }
    }

    @Test fun daysText() {
        assertEquals("Every day", reminder(Reminder.ALL_DAYS).daysText)
        assertEquals("Weekdays", reminder(Reminder.WEEKDAYS).daysText)
        assertEquals("Weekends", reminder(Reminder.WEEKEND).daysText)
        assertEquals("No days picked", reminder(0).daysText)
        assertEquals("Mon, Wed, Sun", reminder(0b1000101).daysText)
    }

    @Test fun jsonRoundTrip() {
        val r = Reminder("id", "Meds", 8, 5, 0b0010101, enabled = false, addAsGoal = false, createdAt = 10, updatedAt = 20, deleted = true)
        assertEquals(r, Reminder.fromJson(JSONObject(r.toJson().toString())))
        val alarm = r.copy(alarm = true, everyMinutes = 2 * Reminder.DAY_MINUTES + 60, startAt = 123_456)
        assertEquals(alarm, Reminder.fromJson(JSONObject(alarm.toJson().toString())))
        val onDemand = Reminder.onDemand("Leaving for the night", "☑ Keys\n☐ Wallet")
        assertEquals("☐ Keys\n☐ Wallet", onDemand.steps)
        assertEquals(onDemand, Reminder.fromJson(JSONObject(onDemand.toJson().toString())))
    }

    @Test fun onDemandRoutinesNeverScheduleAndStayVisible() {
        val r = Reminder.onDemand("Leaving for the night", "☐ Keys\n☐ Wallet\n☐ Charger")
        assertEquals("On demand", r.daysText)
        assertFalse(r.repeatsByInterval)
        assertEquals(3, r.stepCount)
        assertNull(Reminders.next(r))
        assertEquals(listOf(r.id), ReminderStore.onDemandRoutines(listOf(r, reminder(Reminder.ALL_DAYS))).map { it.id })
        assertEquals(listOf(r.id), ReminderStore.visible(listOf(r)).map { it.id })
    }

    @Test fun intervalDaysText() {
        val r = reminder(0).copy(everyMinutes = 8 * 60, startAt = 1)
        assertTrue(r.repeatsByInterval)
        assertTrue(r.daysText, r.daysText.startsWith("Every 8 hours, from "))
    }

    @Test fun olderFileWithoutOptionalFieldsLoadsWithDefaults() {
        val json = JSONObject("""{"id":"a","text":"Bed","hour":23,"minute":0,"createdAt":1,"updatedAt":1}""")
        val r = Reminder.fromJson(json)
        assertEquals(Reminder.ALL_DAYS, r.days)
        assertTrue(r.enabled)
        assertTrue(r.addAsGoal)
        assertFalse(r.deleted)
        // Files from v0.1 have no alarm or interval: a quiet reminder on set days.
        assertFalse(r.alarm)
        assertFalse(r.repeatsByInterval)
        assertFalse(r.pinPill)
    }

    @Test fun pruneDropsOldOneOffsAndOldDeletedReminders() {
        val now = 100L * 24 * 60 * 60 * 1000
        val list = listOf(
            Reminder("active-old", "Meds", 8, 0, createdAt = 1, updatedAt = 1),
            Reminder("del-recent", "Old", 8, 0, createdAt = 1, updatedAt = now - ReminderStore.HISTORY_MS + 1, deleted = true),
            Reminder("del-old", "Gone", 8, 0, createdAt = 1, updatedAt = now - ReminderStore.HISTORY_MS - 1, deleted = true),
            Reminder("once-recent", "Call", 8, 0, createdAt = 1, updatedAt = now, startAt = now - ReminderStore.ONCE_KEEP_MS + 1, once = true),
            Reminder("once-old", "Past", 8, 0, createdAt = 1, updatedAt = now, startAt = now - ReminderStore.ONCE_KEEP_MS - 1, once = true),
        )
        assertEquals(listOf("active-old", "del-recent", "once-recent"), ReminderStore.prune(list, now).map { it.id })
    }

    @Test fun perDayCustomTimesScheduleFormatNormalizeAndRoundTrip() {
        val weekendOverrides = mapOf(
            DayOfWeek.SATURDAY to 10 * 60 + 30,
            DayOfWeek.SUNDAY to 10 * 60 + 30,
        )
        val meds = Reminder(
            id = "meds",
            text = "Take meds",
            hour = 8,
            minute = 0,
            days = Reminder.ALL_DAYS,
            createdAt = 1,
            updatedAt = 2,
            nudgeMinutes = 15,
            dayTimes = weekendOverrides,
        )
        assertTrue(meds.hasDayTimeOverrides)
        assertTrue(meds.daysText, meds.daysText.contains("Mon–Fri") && meds.daysText.contains("Sat–Sun"))

        // Friday 2026-12-04 09:00 -> next is Saturday 10:30 (not 08:00!).
        val friMorning = at(ROME, "2026-12-04T09:00")
        assertEquals(at(ROME, "2026-12-05T10:30").toInstant().toEpochMilli(), Reminders.next(meds, friMorning))

        // Sunday 2026-12-06 11:00 -> next is Monday 08:00.
        val sunLate = at(ROME, "2026-12-06T11:00")
        assertEquals(at(ROME, "2026-12-07T08:00").toInstant().toEpochMilli(), Reminders.next(meds, sunLate))

        // JSON round trip preserves nudgeMinutes & dayTimes.
        assertEquals(meds, Reminder.fromJson(JSONObject(meds.toJson().toString())))

        // Normalizing when all enabled days share one override time promotes it to base clock.
        val (h, m, clean) = Reminder.normalizeDayTimes(
            baseHour = 8,
            baseMinute = 0,
            days = Reminder.WEEKEND,
            overrides = weekendOverrides,
        )
        assertEquals(10, h)
        assertEquals(30, m)
        assertTrue(clean.isEmpty())

        // resolveOccurrence deduplicates open to-dos with matching text even from another routine ID.
        val open = listOf(Todo("t1", "Take meds", "2026-12-05", 1, 1, reminderId = "other-id", firedAt = 50))
        val decision = Reminders.resolveOccurrence(open, "meds", "Take meds", now = 100)
        assertTrue(decision is Reminders.Occurrence.Reuse)
        assertEquals("t1", (decision as Reminders.Occurrence.Reuse).todoId)
    }

    @Test fun pinPillRoundTripsAndSnoozePresetsAnchorAtDefault() {
        val pinned = reminder(Reminder.ALL_DAYS).copy(pinPill = true)
        assertTrue(Reminder.fromJson(JSONObject(pinned.toJson().toString())).pinPill)
        assertFalse(reminder(Reminder.ALL_DAYS).toJson().has("pinPill"))

        assertEquals(listOf(5, 15, 30), Reminders.snoozePresets(5))
        assertEquals(listOf(10, 30, 60), Reminders.snoozePresets(10))
        assertEquals(listOf(15, 30, 60), Reminders.snoozePresets(15))
        assertEquals(listOf(30, 60, 120), Reminders.snoozePresets(30))
        assertEquals(listOf(30, 60, 120), Reminders.snoozePresets(60))
    }

    @Test fun multipleStickyRemindersStackWithoutOverridingAndCycleCleanly() {
        val a = dev.junjo.anchor.reminders.ActiveReminderNudge("r1", "t1", "Take meds", count = 0, sinceMs = 100, pinned = true)
        val b = dev.junjo.anchor.reminders.ActiveReminderNudge("r2", "t2", "Drink water", count = 0, sinceMs = 200, pinned = true)

        val one = Reminders.upsertActiveNudge(emptyList(), a)
        assertEquals(listOf("r1"), one.map { it.reminderId })

        // Second sticky reminder goes to front without dropping the first.
        val two = Reminders.upsertActiveNudge(one, b)
        assertEquals(listOf("r2", "r1"), two.map { it.reminderId })

        // Re-nudging r1 refreshes it in place at index 0 with zero duplicates.
        val refreshed = Reminders.upsertActiveNudge(two, a.copy(count = 1))
        assertEquals(listOf("r1", "r2"), refreshed.map { it.reminderId })
        assertEquals(1, refreshed.first().count)

        // Cycle index wraps cleanly.
        assertEquals(0, Reminders.nextCycleIndex(0, 1))
        assertEquals(1, Reminders.nextCycleIndex(0, 2))
        assertEquals(0, Reminders.nextCycleIndex(1, 2))
        assertEquals(2, Reminders.nextCycleIndex(1, 3))
        assertEquals(0, Reminders.nextCycleIndex(2, 3))
    }

    @Test fun linkedReminderIdsCollectsAllNotificationsNudgesAndSnoozesForCompletedTodo() {
        val linked = Reminders.linkedReminderIds(
            todoId = "t1",
            todoReminderId = "r-primary",
            nudgeEntries = mapOf(
                "r-nudge" to "1000|t1|1|NUDGE",
                "r-other-nudge" to "1000|t2|0|PIN",
            ),
            snoozeEntries = mapOf(
                "r-snooze" to "2000|t1",
                "r-other-snooze" to "2000|t2",
            ),
            firedTodoEntries = mapOf(
                "r-once" to "t1",
                "r-other-once" to "t3",
            ),
        )
        assertEquals(setOf("r-primary", "r-nudge", "r-snooze", "r-once"), linked)
    }
}
