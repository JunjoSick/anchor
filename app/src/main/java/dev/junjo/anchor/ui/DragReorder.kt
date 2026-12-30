package dev.junjo.anchor.ui

import kotlin.math.pow

internal data class DragItemLayout(
    val key: String,
    val listIndex: Int,
    val offset: Int,
    val size: Int,
)

internal data class SwapStep(
    val targetIndex: Int,
    val offsetDelta: Float,
    val touchesFirstVisible: Boolean,
)

/**
 * Computes vertical auto-scroll velocity (px/sec) for a dragged row whose visual bounds
 * (`itemTop..itemBottom`, in LazyList content coordinates where `0f` is directly below
 * `beforeContentPadding` / the top app bar) approach the visible viewport edges.
 *
 * Negative velocity scrolls upward (revealing earlier rows); positive velocity scrolls downward.
 */
internal fun computeAutoScrollPxPerSec(
    itemTop: Float,
    itemBottom: Float,
    visibleTop: Float,
    visibleBottom: Float,
    edgePx: Float,
    minSpeedPxPerSec: Float,
    maxSpeedPxPerSec: Float,
    canScrollUp: Boolean,
    canScrollDown: Boolean,
): Float {
    val visibleHeight = (visibleBottom - visibleTop).coerceAtLeast(0f)
    if (visibleHeight <= 0f || edgePx <= 0f) return 0f
    // Never let top and bottom hot zones overlap in short (landscape / split-screen) viewports.
    val effectiveEdge = minOf(edgePx, (visibleHeight * 0.28f).coerceAtLeast(1f))

    val upZone = visibleTop + effectiveEdge
    val downZone = visibleBottom - effectiveEdge

    fun velocity(penetrationPx: Float): Float {
        val ratio = (penetrationPx / effectiveEdge).coerceIn(0f, 1.5f)
        val eased = if (ratio <= 1f) ratio.pow(1.35f) else 1f + (ratio - 1f) * 0.6f
        return minSpeedPxPerSec + (maxSpeedPxPerSec - minSpeedPxPerSec) * eased
    }

    return when {
        canScrollUp && itemTop < upZone -> -velocity(upZone - itemTop)
        canScrollDown && itemBottom > downZone -> velocity(itemBottom - downZone)
        else -> 0f
    }
}

/**
 * Checks whether [draggedId] has crossed one or more adjacent visible neighbors in [localIds].
 *
 * Verifies each neighbor's [DragItemLayout.listIndex] matches its expected position relative to
 * the dragged item so a stale `layoutInfo` frame between state mutation and relayout can never
 * trigger a reverse ping-pong swap. Uses edge-past-neighbor-midpoint thresholds (`visualTop <
 * prevCenter` upward, `visualBottom > nextCenter` downward), which guarantees zero bounce-back
 * for any combination of equal or unequal row heights.
 */
internal fun computeDragSwap(
    localIds: List<String>,
    draggedId: String,
    dragOffsetY: Float,
    visibleItems: List<DragItemLayout>,
    spacing: Int,
    firstVisibleItemIndex: Int,
): SwapStep? {
    val idx = localIds.indexOf(draggedId)
    if (idx < 0) return null
    val byKey = visibleItems.associateBy { it.key }
    val dragged = byKey[draggedId] ?: return null

    val visualTop = dragged.offset + dragOffsetY
    val visualBottom = visualTop + dragged.size

    var upTarget = idx
    var upDelta = 0f
    var touchesFirst = dragged.listIndex == firstVisibleItemIndex
    var expectedListIdx = dragged.listIndex - 1
    var cursor = idx - 1
    while (cursor >= 0) {
        val prev = byKey[localIds[cursor]] ?: break
        if (prev.listIndex != expectedListIdx) break
        val prevCenter = prev.offset + prev.size / 2f
        if (visualTop < prevCenter) {
            upTarget = cursor
            upDelta += prev.size + spacing
            if (prev.listIndex == firstVisibleItemIndex) touchesFirst = true
            expectedListIdx--
            cursor--
        } else {
            break
        }
    }
    if (upTarget != idx) {
        return SwapStep(
            targetIndex = upTarget,
            offsetDelta = upDelta,
            touchesFirstVisible = touchesFirst,
        )
    }

    var downTarget = idx
    var downDelta = 0f
    touchesFirst = dragged.listIndex == firstVisibleItemIndex
    expectedListIdx = dragged.listIndex + 1
    cursor = idx + 1
    while (cursor < localIds.size) {
        val next = byKey[localIds[cursor]] ?: break
        if (next.listIndex != expectedListIdx) break
        val nextCenter = next.offset + next.size / 2f
        if (visualBottom > nextCenter) {
            downTarget = cursor
            downDelta -= next.size + spacing
            if (next.listIndex == firstVisibleItemIndex) touchesFirst = true
            expectedListIdx++
            cursor++
        } else {
            break
        }
    }
    if (downTarget != idx) {
        return SwapStep(
            targetIndex = downTarget,
            offsetDelta = downDelta,
            touchesFirstVisible = touchesFirst,
        )
    }

    return null
}
