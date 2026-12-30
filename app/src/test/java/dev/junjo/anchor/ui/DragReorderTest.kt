package dev.junjo.anchor.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DragReorderTest {
    @Test fun autoScrollTriggersBelowTopAppBarWithoutDraggingOverBar() {
        // Content coordinates: visibleTop = 0 is directly under the TopAppBar.
        // At itemTop = 180 (inside a 200px hot zone), upward scroll starts smoothly below the bar.
        val gentle = computeAutoScrollPxPerSec(
            itemTop = 180f,
            itemBottom = 340f,
            visibleTop = 0f,
            visibleBottom = 1600f,
            edgePx = 200f,
            minSpeedPxPerSec = 400f,
            maxSpeedPxPerSec = 1600f,
            canScrollUp = true,
            canScrollDown = true,
        )
        val faster = computeAutoScrollPxPerSec(
            itemTop = 20f,
            itemBottom = 180f,
            visibleTop = 0f,
            visibleBottom = 1600f,
            edgePx = 200f,
            minSpeedPxPerSec = 400f,
            maxSpeedPxPerSec = 1600f,
            canScrollUp = true,
            canScrollDown = true,
        )
        assertTrue("Expected negative upward velocity below top bar, got $gentle", gentle < 0f)
        assertTrue("Expected faster scroll closer to top bar ($faster vs $gentle)", faster < gentle)

        // Middle of the viewport stays stationary.
        assertEquals(
            0f,
            computeAutoScrollPxPerSec(
                itemTop = 600f,
                itemBottom = 760f,
                visibleTop = 0f,
                visibleBottom = 1600f,
                edgePx = 200f,
                minSpeedPxPerSec = 400f,
                maxSpeedPxPerSec = 1600f,
                canScrollUp = true,
                canScrollDown = true,
            ),
            0.001f,
        )

        // Stops scrolling upward once already at the top of the to-do list.
        assertEquals(
            0f,
            computeAutoScrollPxPerSec(
                itemTop = 10f,
                itemBottom = 170f,
                visibleTop = 0f,
                visibleBottom = 1600f,
                edgePx = 200f,
                minSpeedPxPerSec = 400f,
                maxSpeedPxPerSec = 1600f,
                canScrollUp = false,
                canScrollDown = true,
            ),
            0.001f,
        )
    }

    @Test fun autoScrollDownwardAndShortViewportClamp() {
        val down = computeAutoScrollPxPerSec(
            itemTop = 1350f,
            itemBottom = 1510f,
            visibleTop = 0f,
            visibleBottom = 1600f,
            edgePx = 200f,
            minSpeedPxPerSec = 400f,
            maxSpeedPxPerSec = 1600f,
            canScrollUp = true,
            canScrollDown = true,
        )
        assertTrue("Expected positive downward velocity, got $down", down > 0f)

        // Short landscape viewport (300px tall) clamps effective edge so center stays calm.
        assertEquals(
            0f,
            computeAutoScrollPxPerSec(
                itemTop = 100f,
                itemBottom = 200f,
                visibleTop = 0f,
                visibleBottom = 300f,
                edgePx = 240f,
                minSpeedPxPerSec = 400f,
                maxSpeedPxPerSec = 1600f,
                canScrollUp = true,
                canScrollDown = true,
            ),
            0.001f,
        )
    }

    @Test fun staleLayoutInfoNeverPingPongsAfterSwap() {
        // B was just swapped above A in localIds -> [B, A], but LazyColumn hasn't re-laid out yet
        // (layoutInfo still has A at listIndex=0, offset=0 and B at listIndex=1, offset=102).
        val staleVisible = listOf(
            DragItemLayout(key = "A", listIndex = 0, offset = 0, size = 100),
            DragItemLayout(key = "B", listIndex = 1, offset = 102, size = 100),
        )
        val step = computeDragSwap(
            localIds = listOf("B", "A"),
            draggedId = "B",
            dragOffsetY = 40f, // visualBottom would exceed A's old center if stale layout were trusted
            visibleItems = staleVisible,
            spacing = 2,
            firstVisibleItemIndex = 0,
        )
        assertNull("Stale layoutInfo must not trigger a reverse ping-pong swap", step)
    }

    @Test fun unequalHeightSwapHasNoBounceBackAndFlagsFirstVisible() {
        // Short A (60px) at 0..60, Tall B (180px) at 62..242.
        val before = listOf(
            DragItemLayout(key = "A", listIndex = 0, offset = 0, size = 60),
            DragItemLayout(key = "B", listIndex = 1, offset = 62, size = 180),
        )
        val up = computeDragSwap(
            localIds = listOf("A", "B"),
            draggedId = "B",
            dragOffsetY = -34f, // visualTop = 28 < A center (30)
            visibleItems = before,
            spacing = 2,
            firstVisibleItemIndex = 0,
        )
        assertNotNull(up)
        assertEquals(0, up!!.targetIndex)
        assertEquals(62f, up.offsetDelta, 0.001f)
        assertTrue(up.touchesFirstVisible)

        // After relayout: B is at 0..180, A is at 182..242 (center 212), dragOffsetY = -34 + 62 = +28.
        val after = listOf(
            DragItemLayout(key = "B", listIndex = 0, offset = 0, size = 180),
            DragItemLayout(key = "A", listIndex = 1, offset = 182, size = 60),
        )
        val bounce = computeDragSwap(
            localIds = listOf("B", "A"),
            draggedId = "B",
            dragOffsetY = -34f + up.offsetDelta,
            visibleItems = after,
            spacing = 2,
            firstVisibleItemIndex = 0,
        )
        assertNull("Swapped tall item must not immediately bounce back", bounce)
    }

    @Test fun fastDragCrossesMultipleRowsInOneStep() {
        val visible = listOf(
            DragItemLayout(key = "A", listIndex = 2, offset = 0, size = 60),
            DragItemLayout(key = "B", listIndex = 3, offset = 62, size = 60),
            DragItemLayout(key = "C", listIndex = 4, offset = 124, size = 60),
        )
        val step = computeDragSwap(
            localIds = listOf("A", "B", "C"),
            draggedId = "C",
            dragOffsetY = -110f, // visualTop = 14 < A center (30) and B center (92)
            visibleItems = visible,
            spacing = 2,
            firstVisibleItemIndex = 0,
        )
        assertNotNull(step)
        assertEquals(0, step!!.targetIndex)
        assertEquals(124f, step.offsetDelta, 0.001f)
        assertFalse(step.touchesFirstVisible)
    }
}
