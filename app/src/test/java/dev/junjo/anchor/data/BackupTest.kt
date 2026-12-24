package dev.junjo.anchor.data

import dev.junjo.anchor.calendar.AdvanceAlert
import dev.junjo.anchor.calendar.CalendarEvent
import dev.junjo.anchor.calendar.EventRepeat
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class BackupTest {
    @Test fun roundTripPreservesTodosNotesAndReminders() {
        val snapshot = Backup.Snapshot(
            todos = listOf(
                Todo("g1", "Reply to Sam", "2026-11-22", createdAt = 10, updatedAt = 20, pinnedAt = 15, reminderId = "r1", firedAt = 18, order = 1000.0, steps = "☐ Check calendar\n☑ Draft"),
                Todo("g2", "Done thing", "2026-11-22", createdAt = 5, updatedAt = 30, doneAt = 30),
            ),
            notes = listOf(
                Note("n1", "Line 1\nLine 2", createdAt = 1, updatedAt = 2),
            ),
            reminders = listOf(
                Reminder("r1", "Meds", 8, 30, Reminder.ALL_DAYS, enabled = true, addAsGoal = true, createdAt = 3, updatedAt = 4, alarm = true),
                Reminder("r2", "Leave for the night", 9, 0, days = 0, enabled = true, addAsGoal = true, createdAt = 5, updatedAt = 6, steps = "☐ Keys\n☐ Wallet", onDemand = true),
            ),
            events = listOf(
                CalendarEvent("e1", "Dentist", "2026-12-03", startMinute = 570, endMinute = 630, repeat = EventRepeat.NONE, alerts = setOf(AdvanceAlert.DAY_BEFORE_10AM, AdvanceAlert.MORNING_OF), createdAt = 7, updatedAt = 8),
            ),
            counters = listOf(
                Counter("c1", "Med A", count = 24, unit = "pills", defaultDelta = -1, refillAmount = 30, belowThreshold = 10, createdAt = 9, updatedAt = 10),
            ),
        )
        val json = Backup.toJson(snapshot, exportedAt = 999)
        assertEquals(snapshot, Backup.fromJson(json))
        // Backup keeps the v1 top-level keys so old and new versions exchange backups cleanly.
        val obj = org.json.JSONObject(json)
        assertEquals(1, obj.getInt("version"))
        org.junit.Assert.assertTrue(obj.has("goals") && obj.has("notes") && obj.has("reminders") && obj.has("events") && obj.has("counters"))
    }

    @Test fun importsV052BackupWithoutNewOptionalFields() {
        val legacy = """
            {
              "version": 1,
              "exportedAt": 1763832000000,
              "goals": [{"id":"g1","text":"Buy milk","day":"2026-11-22","createdAt":1,"updatedAt":2,"deleted":false}],
              "notes": [{"id":"n1","text":"Idea","createdAt":1,"updatedAt":2,"deleted":false}],
              "reminders": [{"id":"r1","text":"Meds","hour":8,"minute":0,"days":127,"enabled":true,"addAsGoal":true,"createdAt":1,"updatedAt":2,"deleted":false}]
            }
        """.trimIndent()
        val snap = Backup.fromJson(legacy)
        assertEquals(1, snap.todos.size)
        assertEquals("Buy milk", snap.todos[0].text)
        assertEquals(null, snap.todos[0].reminderId)
        assertEquals(null, snap.todos[0].firedAt)
        assertEquals(1, snap.notes.size)
        assertEquals(1, snap.reminders.size)
        assertEquals(0, snap.counters.size)
    }

    @Test fun mergeKeepsNewerCopyAndAddsMissing() {
        val existing = listOf(
            Todo("a", "Old local", "2026-11-22", createdAt = 1, updatedAt = 10),
            Todo("b", "Newer local", "2026-11-22", createdAt = 2, updatedAt = 50),
        )
        val incoming = listOf(
            Todo("a", "Newer backup", "2026-11-22", createdAt = 1, updatedAt = 40),
            Todo("b", "Older backup", "2026-11-22", createdAt = 2, updatedAt = 20),
            Todo("c", "Only in backup", "2026-11-22", createdAt = 3, updatedAt = 30),
        )
        val merged = Backup.mergeById(existing, incoming, Todo::id, Todo::updatedAt)
        assertEquals(listOf("Newer backup", "Newer local", "Only in backup"), merged.map { it.text })
    }

    @Test fun rejectsUnrelatedJson() {
        try {
            Backup.fromJson("""{"hello":"world"}""")
            fail("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test fun summaryMessageFormatsCleanly() {
        assertEquals("Restored 1 to-do, 2 notes, 1 reminder", Backup.Summary(1, 2, 1).message())
        assertEquals("Restored 3 to-dos", Backup.Summary(3, 0, 0).message())
        assertEquals("Backup imported (nothing active to restore)", Backup.Summary(0, 0, 0).message())
    }
}
