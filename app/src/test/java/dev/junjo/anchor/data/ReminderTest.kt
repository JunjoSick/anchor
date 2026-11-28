package dev.junjo.anchor.data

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
}
