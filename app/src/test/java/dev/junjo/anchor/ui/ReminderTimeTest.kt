package dev.junjo.anchor.ui

import dev.junjo.anchor.TestClocks.ROME
import dev.junjo.anchor.TestClocks.at
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime

class ReminderTimeTest {
    private fun ms(iso: String) = at(ROME, iso).toInstant().toEpochMilli()

    @Test fun shortcutIsRelativeToSaveEvenAcrossMidnight() {
        val choice = ReminderTime(30)
        assertEquals(ms("2027-01-01T00:15"), choice.target(ms("2026-12-31T23:45"), ROME))
        assertEquals(ms("2027-01-01T00:18"), choice.target(ms("2026-12-31T23:48"), ROME))
    }

    @Test fun clockTimeStaysFixedUntilItPasses() {
        val choice = ReminderTime(30, LocalTime.of(9, 15))
        assertEquals(ms("2026-12-15T09:15"), choice.target(ms("2026-12-15T08:40"), ROME))
        assertEquals(ms("2026-12-16T09:15"), choice.target(ms("2026-12-15T09:15"), ROME))
    }

    @Test fun dateAndRepeatStartAtTheMinuteShownInQuickAdd() {
        val now = ms("2026-12-31T23:45") + 59_999
        assertEquals(LocalDateTime.parse("2027-01-01T00:15"), ReminderTime(30).localTarget(now, ROME))
        val chosen = ReminderTime(clock = LocalTime.of(7, 45))
        assertEquals(LocalDateTime.parse("2027-01-01T07:45"), chosen.localTarget(now, ROME))
    }
}
