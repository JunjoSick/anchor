package dev.junjo.anchor.anchor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnchorPolicyTest {
    private val ignored = setOf("dev.junjo.anchor", "com.android.launcher3", "com.android.systemui", "android")
    private val labels = mapOf(
        "com.amazon.kindle" to "Kindle",
        "com.whatsapp" to "WhatsApp",
        "com.instagram.android" to "Instagram",
        "com.google.android.calendar" to "Calendar",
    )
    private fun labelOf(pkg: String) = labels[pkg] ?: pkg

    private fun item(id: String, pkg: String? = "com.amazon.kindle", createdAt: Long = 1_000L) =
        AnchorItem(id = id, label = pkg?.let(::labelOf) ?: id, packageName = pkg, createdAt = createdAt)

    @Test fun recentCandidateDetectsFiveSecondsTooLateAndIgnoresLauncherAndShade() {
        val t0 = 100_000L
        val events = listOf(
            AppEvent("com.amazon.kindle", t0),
            AppEvent("com.android.systemui", t0 + 4_000L),
            AppEvent("com.whatsapp", t0 + 5_000L),
            AppEvent("com.android.launcher3", t0 + 9_000L),
            AppEvent("dev.junjo.anchor", t0 + 10_000L),
        )
        // 8 seconds after switching to WhatsApp -> suggest Kindle!
        val recent = AnchorPolicy.recentCandidate(events, ignored, now = t0 + 13_000L)
        assertTrue(recent.suggestPrevious)
        assertEquals("com.amazon.kindle", recent.previous?.packageName)
        assertEquals("com.whatsapp", recent.current?.packageName)
        assertEquals(8_000L, recent.switchedAgoMs)

        // 40 seconds after switching -> no longer suggests previous.
        val older = AnchorPolicy.recentCandidate(events, ignored, now = t0 + 45_000L)
        assertFalse(older.suggestPrevious)
        assertEquals("com.whatsapp", older.current?.packageName)
    }

    @Test fun chainHopDetectsRapidAppAToAppBToAppCEvenAcrossLauncherAndSingleBatch() {
        val t0 = 1_000_000L
        val pushed = AnchorPolicy.push(
            AnchorState(),
            item("a1", "com.amazon.kindle", createdAt = t0),
            startAway = false,
            hasUsageAccess = true,
            now = t0,
        ).state
        assertEquals(AnchorPhase.ON_APP, pushed.phase)

        // Single detour to WhatsApp + going Home/Shade + back to WhatsApp stays calm AWAY.
        val detour = AnchorPolicy.processTransitions(
            pushed,
            listOf(
                AppEvent("com.android.systemui", t0 + 1_000L),
                AppEvent("com.whatsapp", t0 + 2_000L),
                AppEvent("com.android.launcher3", t0 + 4_000L),
                AppEvent("com.whatsapp", t0 + 5_000L),
            ),
            ignored,
            ::labelOf,
            now = t0 + 6_000L,
        )
        assertFalse(detour.driftTriggered)
        assertEquals(AnchorPhase.AWAY, detour.state.phase)
        assertEquals("com.whatsapp", detour.state.top?.detourPackage)

        // Hopping WhatsApp -> Home -> Instagram triggers DRIFT_STOP!
        val drift = AnchorPolicy.processTransitions(
            detour.state,
            listOf(
                AppEvent("com.android.launcher3", t0 + 10_000L),
                AppEvent("com.instagram.android", t0 + 11_000L),
            ),
            ignored,
            ::labelOf,
            now = t0 + 12_000L,
        )
        assertTrue(drift.driftTriggered)
        assertEquals(AnchorPhase.DRIFT_STOP, drift.state.phase)
        assertEquals("com.instagram.android", drift.state.top?.lastDriftPackage)
        assertEquals("Instagram", drift.state.top?.lastDriftLabel)
        assertEquals(1, drift.state.top?.driftCount)

        // Also catches a rapid A -> B -> C hop inside ONE sparse polling batch!
        val singleBatch = AnchorPolicy.processTransitions(
            pushed,
            listOf(
                AppEvent("com.whatsapp", t0 + 2_000L),
                AppEvent("com.instagram.android", t0 + 4_000L),
            ),
            ignored,
            ::labelOf,
            now = t0 + 8_000L,
        )
        assertTrue(singleBatch.driftTriggered)
        assertEquals(AnchorPhase.DRIFT_STOP, singleBatch.state.phase)
        assertEquals("WhatsApp", singleBatch.state.top?.detourLabel)
        assertEquals("Instagram", singleBatch.state.top?.lastDriftLabel)
    }

    @Test fun returningToAnchoredAppCalmsBackToOnApp() {
        val t0 = 500_000L
        val away = AnchorPolicy.push(
            AnchorState(),
            item("a1", "com.amazon.kindle", createdAt = t0).copy(leftAt = t0, detourPackage = "com.whatsapp"),
            startAway = true,
            hasUsageAccess = true,
            now = t0,
        ).state
        val back = AnchorPolicy.processTransitions(
            away,
            listOf(AppEvent("com.amazon.kindle", t0 + 15_000L)),
            ignored,
            ::labelOf,
            now = t0 + 16_000L,
        )
        assertFalse(back.driftTriggered)
        assertEquals(AnchorPhase.ON_APP, back.state.phase)
        assertNull(back.state.top?.leftAt)
        assertNull(back.state.top?.detourPackage)
    }

    @Test fun pollCadenceStopsWhenIdleManualOrStopWallAndBacksOffAfterTenMinutes() {
        val t0 = 2_000_000L
        assertEquals(0L, AnchorPolicy.pollIntervalMs(AnchorState(), t0))

        val manual = AnchorPolicy.push(AnchorState(), item("m1", pkg = null, createdAt = t0), startAway = true, hasUsageAccess = true, now = t0).state
        assertEquals(0L, AnchorPolicy.pollIntervalMs(manual, t0))

        val onApp = AnchorPolicy.push(AnchorState(), item("a1", "com.amazon.kindle", createdAt = t0), startAway = false, hasUsageAccess = true, now = t0).state
        assertEquals(AnchorPolicy.POLL_ON_APP_MS, AnchorPolicy.pollIntervalMs(onApp, t0))

        val awayFast = onApp.copy(
            stack = listOf(onApp.top!!.copy(leftAt = t0)),
            phase = AnchorPhase.AWAY,
        )
        assertEquals(AnchorPolicy.POLL_AWAY_FAST_MS, AnchorPolicy.pollIntervalMs(awayFast, t0 + 2 * AnchorPolicy.MINUTE))
        assertEquals(AnchorPolicy.POLL_AWAY_SLOW_MS, AnchorPolicy.pollIntervalMs(awayFast, t0 + 11 * AnchorPolicy.MINUTE))
        assertEquals(0L, AnchorPolicy.pollIntervalMs(awayFast.copy(phase = AnchorPhase.DRIFT_STOP), t0 + 1_000L))
    }

    @Test fun stackCapOfThreeRaisesDepthWarningEvictsOldestAndSupportsAnchorDetour() {
        val t0 = 10_000L
        var s = AnchorState()
        s = AnchorPolicy.push(s, item("1", "com.amazon.kindle", t0), startAway = false, hasUsageAccess = true, now = t0).state
        assertFalse(s.depthWarning)

        // Detour WhatsApp -> Calendar, then user taps "Anchor WhatsApp too" (depth 2).
        val drift = AnchorPolicy.processTransitions(
            s,
            listOf(AppEvent("com.whatsapp", t0 + 1_000L), AppEvent("com.google.android.calendar", t0 + 2_000L)),
            ignored,
            ::labelOf,
            now = t0 + 3_000L,
        ).state
        val promoted = AnchorPolicy.anchorDetour(drift, newId = "2", hasUsageAccess = true, now = t0 + 4_000L)
        assertNull(promoted.evictedOldest)
        assertEquals(listOf("Kindle", "WhatsApp"), promoted.state.stack.map { it.label })
        assertEquals("com.google.android.calendar", promoted.state.top?.detourPackage)
        assertFalse(promoted.state.depthWarning)

        // Pushing a 3rd layer raises depthWarning circuit breaker.
        val third = AnchorPolicy.push(promoted.state, item("3", "com.google.android.calendar", t0 + 5_000L), startAway = false, hasUsageAccess = true, now = t0 + 5_000L)
        assertTrue(third.state.depthWarning)
        assertEquals(3, third.state.depth)
        assertNull(third.evictedOldest)

        // Pushing a 4th evicts the oldest ("Kindle") so the caller parks it on To-do.
        val fourth = AnchorPolicy.push(third.state, item("4", "com.instagram.android", t0 + 6_000L), startAway = false, hasUsageAccess = true, now = t0 + 6_000L)
        assertEquals("Kindle", fourth.evictedOldest?.label)
        assertEquals(listOf("WhatsApp", "Calendar", "Instagram"), fourth.state.stack.map { it.label })

        // Popping returns to the underlying layer in AWAY mode.
        val popped = AnchorPolicy.pop(fourth.state, hasUsageAccess = true, now = t0 + 7_000L)
        assertEquals("Instagram", popped.popped?.label)
        assertEquals("Calendar", popped.state.top?.label)
        assertEquals(AnchorPhase.AWAY, popped.state.phase)
    }

    @Test fun formatAwayMinutesExtractSharedTextAndJsonRoundTrip() {
        assertEquals("<1m", AnchorPolicy.formatAwayMinutes(1_000L, 45_000L))
        assertEquals("4m", AnchorPolicy.formatAwayMinutes(0L, 4 * AnchorPolicy.MINUTE + 30_000L))
        assertEquals("1h", AnchorPolicy.formatAwayMinutes(0L, 60 * AnchorPolicy.MINUTE))
        assertEquals("1h 12m", AnchorPolicy.formatAwayMinutes(0L, 72 * AnchorPolicy.MINUTE))

        assertEquals(
            "Deep Focus article" to "https://example.com/adhd",
            AnchorPolicy.extractSharedText("Deep Focus article", "Check this out https://example.com/adhd."),
        )
        assertEquals(
            "example.com" to "https://www.example.com/path",
            AnchorPolicy.extractSharedText(null, "https://www.example.com/path"),
        )

        val state = AnchorState(
            stack = listOf(
                AnchorItem(
                    id = "a1",
                    label = "Kindle",
                    packageName = "com.amazon.kindle",
                    note = "ch 4",
                    uri = "https://example.com/book",
                    isImageUri = false,
                    createdAt = 100L,
                    leftAt = 200L,
                    detourPackage = "com.whatsapp",
                    detourLabel = "WhatsApp",
                    driftCount = 2,
                ),
            ),
            phase = AnchorPhase.AWAY,
            depthWarning = false,
            longAwayPrompt = false,
            driftAt = 300L,
            nextNudgeAt = 400L,
        )
        assertEquals(state, AnchorPolicy.fromJson(AnchorPolicy.toJson(state)))
    }
}
