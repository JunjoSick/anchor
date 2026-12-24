package dev.junjo.anchor.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CounterTest {
    private fun meds(
        id: String = "c1",
        name: String = "Pill A",
        count: Int = 10,
        belowThreshold: Int? = 10,
        lowAlerted: Boolean = false,
        lowTodoId: String? = null,
    ) = Counter(
        id = id,
        name = name,
        count = count,
        unit = "pills",
        defaultDelta = -1,
        refillAmount = 30,
        belowThreshold = belowThreshold,
        lowAddTodo = true,
        lowAlarm = false,
        lowAlerted = lowAlerted,
        lowTodoId = lowTodoId,
        createdAt = 1L,
        updatedAt = 2L,
    )

    @Test fun counterAndLinksJsonRoundTrip() {
        val c = meds(lowAlerted = true, lowTodoId = "todo-refill").copy(spoiler = true, lowAlarm = true, order = 2000.0)
        assertEquals(c, Counter.fromJson(JSONObject(c.toJson().toString())))

        val link = CounterLink(counterId = "c1", delta = -2, skipped = true, appliedDelta = -2)
        assertEquals(link, CounterLink.fromJson(JSONObject(link.toJson().toString())))

        val todo = Todo(
            id = "t1",
            text = "Take meds",
            day = "2026-12-23",
            createdAt = 10,
            updatedAt = 20,
            counters = listOf(CounterLink("c1", -1), CounterLink("c2", -2, skipped = true)),
            refillCounterId = "c9",
        )
        assertEquals(todo, Todo.fromJson(JSONObject(todo.toJson().toString())))

        // Empty counters stay omitted from Todo JSON for clean backward compatibility.
        val plain = Todo("t2", "Plain", "2026-12-23", 1, 2)
        assertFalse(plain.toJson().has("counters"))
        assertFalse(plain.toJson().has("refillCounterId"))

        val routine = Reminder(
            id = "r1",
            text = "Take meds",
            hour = 8,
            minute = 0,
            createdAt = 1,
            updatedAt = 2,
            counters = listOf(CounterLink("c1", -1), CounterLink("c2", -1)),
        )
        assertEquals(routine, Reminder.fromJson(JSONObject(routine.toJson().toString())))
    }

    @Test fun thresholdHysteresisAlertsOnceAtBelowTenAndRearmsOnRefill() {
        // 11 -> 10: still >= 10, no alert.
        val atTen = CounterTransitions.applyDelta(meds(count = 11), -1, now = 100)
        assertEquals(10, atTen.after.count)
        assertFalse(atTen.after.isLow)
        assertFalse(atTen.shouldNotifyLow)
        assertFalse(atTen.shouldEnsureRefillTodo)

        // 10 -> 9: crosses strictly below 10 -> fires low alert + refill todo, latches lowAlerted.
        val crossed = CounterTransitions.applyDelta(atTen.after, -1, now = 200)
        assertEquals(9, crossed.after.count)
        assertEquals(-1, crossed.actualDelta)
        assertTrue(crossed.after.isLow)
        assertTrue(crossed.after.lowAlerted)
        assertTrue(crossed.shouldNotifyLow)
        assertFalse(crossed.shouldNotifyZero)
        assertTrue(crossed.shouldEnsureRefillTodo)

        // 9 -> 8: already alerted -> silent, no duplicate spam.
        val nextDay = CounterTransitions.applyDelta(crossed.after, -1, now = 300)
        assertEquals(8, nextDay.after.count)
        assertTrue(nextDay.after.lowAlerted)
        assertFalse(nextDay.shouldNotifyLow)
        assertFalse(nextDay.shouldNotifyZero)
        assertFalse(nextDay.shouldEnsureRefillTodo)

        // 1 -> 0: hits zero safety net -> fires depleted alert once.
        val hitZero = CounterTransitions.applyDelta(meds(count = 1, lowAlerted = true), -1, now = 400)
        assertEquals(0, hitZero.after.count)
        assertEquals(-1, hitZero.actualDelta)
        assertFalse(hitZero.shouldNotifyLow)
        assertTrue(hitZero.shouldNotifyZero)
        assertTrue(hitZero.shouldEnsureRefillTodo)

        // 0 -> -2 clamps to 0 with actualDelta = 0 so Undo never invents phantom pills!
        val clamped = CounterTransitions.applyDelta(hitZero.after, -2, now = 500)
        assertEquals(0, clamped.after.count)
        assertEquals(0, clamped.actualDelta)
        assertFalse(clamped.shouldNotifyZero)

        // Refill +30: 0 -> 30 clears lowAlerted, cancels notification, clears lowTodoId.
        val refilled = CounterTransitions.applyDelta(hitZero.after.copy(lowTodoId = "refill-1"), 30, now = 600)
        assertEquals(30, refilled.after.count)
        assertFalse(refilled.after.isLow)
        assertFalse(refilled.after.lowAlerted)
        assertNull(refilled.after.lowTodoId)
        assertTrue(refilled.shouldCancelNotification)
        assertTrue(refilled.clearedLow)
    }

    @Test fun undoAcrossThresholdCancelsAlertAndResetsLatch() {
        val crossed = CounterTransitions.applyDelta(meds(count = 10), -1, now = 100)
        assertTrue(crossed.shouldNotifyLow)
        assertTrue(crossed.after.lowAlerted)

        val undone = CounterTransitions.applyDelta(crossed.after.copy(lowTodoId = "auto-1"), +1, now = 105, isUndo = true)
        assertEquals(10, undone.after.count)
        assertFalse(undone.after.lowAlerted)
        assertTrue(undone.shouldCancelNotification)
        assertTrue(undone.clearedLow)
        assertFalse(undone.shouldNotifyLow)
    }

    @Test fun singleJumpFromAboveThresholdToZeroFiresSingleNotification() {
        val jump = CounterTransitions.applyDelta(meds(count = 10, belowThreshold = 10), -10, now = 100)
        assertEquals(0, jump.after.count)
        assertTrue(jump.shouldNotifyLow)
        assertFalse(jump.shouldNotifyZero)
        assertTrue(jump.shouldEnsureRefillTodo)
    }

    @Test fun tallyCounterCountsUpWithoutLowAlerts() {
        val tally = Counter.new("Water glasses", count = 0, defaultDelta = 1, refillAmount = null, belowThreshold = null)
        val step = CounterTransitions.applyDelta(tally, +1, now = 100)
        assertEquals(1, step.after.count)
        assertFalse(step.after.isLow)
        assertFalse(step.shouldNotifyLow)
        assertEquals("+1", tally.deltaLabel())
    }
}
