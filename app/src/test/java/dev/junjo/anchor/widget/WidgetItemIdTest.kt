package dev.junjo.anchor.widget

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Glance's LazyColumn throws for item ids at or below -2^62 (its reserved implicit-id range),
 * and the widget then shows "Can't show content". Every row id must stay clear of that.
 */
class WidgetItemIdTest {
    private val reservedEnd = -0x4_000_000_000_000_000L

    @Test
    fun idsNeverFallInGlanceReservedRange() {
        val keys = listOf("", "a", "Today", "Today (+4 more)", "📅 09:30 Dentist · +2", "🌙 Tomorrow 08:00 · Train") +
            (0 until 5_000).map { "key-$it-${it * 7919}" }
        for (kind in 1..6) for (key in keys) {
            val id = stableId(kind, key)
            assertTrue("kind=$kind key=$key id=$id", id > reservedEnd)
            assertTrue("kind=$kind key=$key id=$id", id >= 0)
        }
    }

    @Test
    fun kindsDoNotCollideForSameKey() {
        val key = "same-id"
        val ids = (1..6).map { stableId(it, key) }
        assertTrue(ids.toSet().size == ids.size)
        assertNotEquals(stableId(4, key), stableId(6, key))
    }
}
