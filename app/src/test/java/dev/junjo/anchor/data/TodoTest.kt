package dev.junjo.anchor.data

import dev.junjo.anchor.TestClocks.ROME
import dev.junjo.anchor.TestClocks.at
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class TodoTest {
    private fun todo(
        id: String,
        day: String = "2026-11-14",
        createdAt: Long = 0,
        updatedAt: Long = createdAt,
        doneAt: Long? = null,
        deleted: Boolean = false,
        pinnedAt: Long? = null,
        reminderId: String? = null,
        firedAt: Long? = null,
        order: Double? = null,
        steps: String? = null,
    ) = Todo(id, "To-do $id", day, createdAt, updatedAt, doneAt, deleted, pinnedAt, reminderId, firedAt, order, steps)

    private fun ms(text: String) = at(ROME, text).toInstant().toEpochMilli()

    @Test fun activeIsUndoneUndeletedInTheOrderAdded() {
        val todos = listOf(
            todo("c", createdAt = 3),
            todo("a", createdAt = 1),
            todo("done", createdAt = 0, doneAt = 5),
            todo("gone", deleted = true),
            todo("b", createdAt = 2),
        )
        assertEquals(listOf("a", "b", "c"), todos.active().map { it.id })
    }

    @Test fun pinnedTodosComeFirstMostRecentOnTop() {
        val todos = listOf(
            todo("a", createdAt = 1),
            todo("b", createdAt = 2, pinnedAt = 100),
            todo("c", createdAt = 3, pinnedAt = 200),
            todo("d", createdAt = 4),
        )
        assertEquals(listOf("c", "b", "a", "d"), todos.active().map { it.id })
    }

    @Test fun carriedOverAcrossMonthAndYearEnds() {
        val todos = listOf(todo("old", day = "2026-11-30"), todo("today", day = "2026-12-01"), todo("done", day = "2026-11-30", doneAt = 1))
        assertEquals(listOf("old"), todos.carriedOver(today = "2026-12-01").map { it.id })
        val newYear = listOf(todo("old", day = "2026-12-31"), todo("today", day = "2027-01-01"))
        assertEquals(listOf("old"), newYear.carriedOver(today = "2027-01-01").map { it.id })
        assertEquals(emptyList<Todo>(), newYear.carriedOver(today = "2026-12-31"))
    }

    @Test fun doneTodayStartsAtMidnightNewestFirst() {
        val midnight = ms("2026-11-14T00:00")
        val todos = listOf(
            todo("yesterday", doneAt = ms("2026-11-13T23:59")),
            todo("midnight", doneAt = midnight),
            todo("noon", doneAt = ms("2026-11-14T12:00")),
            todo("deleted", doneAt = ms("2026-11-14T13:00"), deleted = true),
            todo("open"),
        )
        assertEquals(listOf("noon", "midnight"), todos.doneToday(startOfDay = midnight).map { it.id })
    }

    @Test fun staleAfterThreeDaysUntouchedIncludesTopOrdinaryButNeverRoutine() {
        val now = 10L * 24 * 60 * 60 * 1000
        val todos = listOf(
            todo("exact-3d", updatedAt = now - STALE_MS),
            todo("just-under", updatedAt = now - STALE_MS + 1),
            todo("pinned", updatedAt = now - STALE_MS * 2, pinnedAt = 1),
            todo("ordered-top", updatedAt = now - STALE_MS * 2, order = -1000.0),
            todo("routine", updatedAt = now - STALE_MS * 2, reminderId = "r1", firedAt = 1),
            todo("done", updatedAt = now - STALE_MS * 2, doneAt = now),
            todo("deleted", updatedAt = now - STALE_MS * 2, deleted = true),
        )
        assertEquals(listOf("ordered-top", "pinned", "exact-3d"), todos.stale(now).map { it.id })
        // Touching updatedAt (what keep() does) resets the 3-day window.
        val kept = listOf(todo("exact-3d", updatedAt = now))
        assertEquals(emptyList<Todo>(), kept.stale(now + STALE_MS - 1))
        assertEquals(listOf("exact-3d"), kept.stale(now + STALE_MS).map { it.id })
    }

    @Test fun manualReorderMovesItemWithoutTouchingNeighborsUpdatedAt() {
        val initial = listOf(
            todo("a", createdAt = 1, updatedAt = 10, order = 1000.0),
            todo("b", createdAt = 2, updatedAt = 20, order = 2000.0),
            todo("c", createdAt = 3, updatedAt = 30, order = 3000.0),
        )
        // Move c between a and b.
        val mid = reorderBetween(initial, movedId = "c", beforeId = "a", afterId = "b", now = 999)
        assertEquals(listOf("a", "c", "b"), mid.active().map { it.id })
        assertEquals(10L, mid.first { it.id == "a" }.updatedAt)
        assertEquals(20L, mid.first { it.id == "b" }.updatedAt)
        assertEquals(999L, mid.first { it.id == "c" }.updatedAt)

        // Move b to top.
        val top = reorderBetween(mid, movedId = "b", beforeId = null, afterId = "a", now = 1001)
        assertEquals(listOf("b", "a", "c"), top.active().map { it.id })

        // Move b to bottom.
        val bottom = reorderBetween(top, movedId = "b", beforeId = "c", afterId = null, now = 1002)
        assertEquals(listOf("a", "c", "b"), bottom.active().map { it.id })
    }

    @Test fun manualReorderRebalancesWhenGapCollapsesPreservingNeighborsUpdatedAt() {
        val tight = listOf(
            todo("a", createdAt = 1, updatedAt = 10, order = 1000.0),
            todo("b", createdAt = 2, updatedAt = 20, order = 1000.0 + 1e-9),
            todo("c", createdAt = 3, updatedAt = 30, order = 2000.0),
        )
        val rebalanced = reorderBetween(tight, movedId = "c", beforeId = "a", afterId = "b", now = 5000)
        assertEquals(listOf("a", "c", "b"), rebalanced.active().map { it.id })
        assertEquals(1000.0, rebalanced.first { it.id == "a" }.order!!, 0.0)
        assertEquals(2000.0, rebalanced.first { it.id == "c" }.order!!, 0.0)
        assertEquals(3000.0, rebalanced.first { it.id == "b" }.order!!, 0.0)
        // Neighbors keep their original updatedAt so 3-day staleness timers stay accurate.
        assertEquals(10L, rebalanced.first { it.id == "a" }.updatedAt)
        assertEquals(20L, rebalanced.first { it.id == "b" }.updatedAt)
        assertEquals(5000L, rebalanced.first { it.id == "c" }.updatedAt)
    }

    @Test fun batchReorderTopKPlacesPickedFirstAndPreservesUntouchedOrderAndStaleness() {
        val initial = listOf(
            todo("a", createdAt = 1, updatedAt = 10, order = 1000.0),
            todo("b", createdAt = 2, updatedAt = 20, order = 2000.0),
            todo("c", createdAt = 3, updatedAt = 30, order = 3000.0),
            todo("d", createdAt = 4, updatedAt = 40, order = 4000.0),
            todo("done", createdAt = 5, updatedAt = 50, doneAt = 60, order = 500.0),
        )
        // Pick only top 2: d then b. Remaining active items (a, c) stay in relative order underneath.
        val ranked = reorderAll(initial, orderedIds = listOf("d", "b"), touchedIds = setOf("d", "b"), now = 9000)
        assertEquals(listOf("d", "b", "a", "c"), ranked.active().map { it.id })
        assertEquals(9000L, ranked.first { it.id == "d" }.updatedAt)
        assertEquals(9000L, ranked.first { it.id == "b" }.updatedAt)
        assertEquals(10L, ranked.first { it.id == "a" }.updatedAt)
        assertEquals(30L, ranked.first { it.id == "c" }.updatedAt)
        assertEquals(50L, ranked.first { it.id == "done" }.updatedAt)

        // No-op when final active order is unchanged returns the exact same list.
        val unchanged = reorderAll(ranked, orderedIds = listOf("d", "b", "a", "c"), touchedIds = setOf("d"), now = 9999)
        assertEquals(ranked, unchanged)
        assertEquals(9000L, unchanged.first { it.id == "d" }.updatedAt)
    }

    @Test fun stepsProgressAndJsonRoundTrip() {
        val withSteps = todo("s", order = 1500.0, steps = "☐ Keys\n☑ Wallet\n☐ Meds")
        assertEquals(3, withSteps.checklistItems.size)
        assertEquals("1/3", withSteps.stepsProgress)
        val cases = listOf(
            todo("a", doneAt = 42),
            todo("b", pinnedAt = 99),
            todo("c", deleted = true),
            todo("d", reminderId = "r1", firedAt = 123_456),
            withSteps,
        )
        for (t in cases) {
            assertEquals(t, Todo.fromJson(JSONObject(t.toJson().toString())))
        }
        // A v0.5.2 JSON entry without reminderId, firedAt, order or steps loads with nulls.
        val legacy = JSONObject("""{"id":"old","text":"Call Sam","day":"2026-11-22","createdAt":10,"updatedAt":20,"deleted":false}""")
        assertEquals(Todo("old", "Call Sam", "2026-11-22", 10, 20), Todo.fromJson(legacy))
    }

    @Test fun todayVsWheneverPartitioningAndRelaxedStaleness() {
        val now = 20L * 24 * 60 * 60 * 1000
        val todayFresh = todo("t1", updatedAt = now - STALE_MS + 100, order = 1000.0)
        val todayStale = todo("t2", updatedAt = now - STALE_MS, order = 2000.0)
        val whenever5d = todo("w1", updatedAt = now - 5L * 24 * 60 * 60 * 1000, order = 1000.0).copy(later = true)
        val whenever14d = todo("w2", updatedAt = now - WHENEVER_STALE_MS, order = 2000.0).copy(later = true)
        val list = listOf(todayFresh, todayStale, whenever5d, whenever14d)

        assertEquals(listOf("t1", "t2"), list.active().map { it.id })
        assertEquals(listOf("w1", "w2"), list.whenever().map { it.id })
        assertEquals(4, list.allOpen().size)
        // Today goes stale at 3d; Whenever stays fresh at 5d and goes stale at 14d.
        assertEquals(listOf("t2", "w2"), list.stale(now).map { it.id })
        assertEquals(whenever5d, Todo.fromJson(JSONObject(whenever5d.toJson().toString())))
    }

    @Test fun spoilerMaskingInlineAndFullAndJsonRoundTrip() {
        val full = todo("s1").copy(text = "Call Dr. Rossi", spoiler = true)
        assertEquals(true, full.isMaskedByDefault)
        assertEquals(Todo.MASKED_FULL, full.displayText(revealed = false))
        assertEquals("Call Dr. Rossi", full.displayText(revealed = true))
        assertEquals(full, Todo.fromJson(JSONObject(full.toJson().toString())))

        val inline = todo("s2").copy(text = "Pharmacy ||pick up script||")
        assertEquals(true, inline.isMaskedByDefault)
        assertEquals("Pharmacy ••••", inline.displayText(revealed = false))
        assertEquals("Pharmacy pick up script", inline.displayText(revealed = true))

        // Whole-item spoiler masks even inline-tagged text without stripping delimiters.
        val both = inline.copy(spoiler = true)
        assertEquals(Todo.MASKED_FULL, both.displayText(revealed = false))
        assertEquals("Pharmacy pick up script", both.displayText(revealed = true))
    }
}
