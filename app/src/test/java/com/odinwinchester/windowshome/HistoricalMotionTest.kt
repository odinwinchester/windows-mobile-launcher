package com.odinwinchester.windowshome

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoricalMotionTest {
    @Test fun flipSwitchesContentAtTheEdgeWithoutMirroringAndReturns() {
        val playback = HistoricalPlayback(0)
        val effect = HistoricalEffect.FLIP
        fun frame(at: Long) = playback.sample(effect, 2, at)
        assertEquals(0, frame(0).flipFace)
        assertEquals(0, frame(effect.period + effect.duration / 4).flipFace)
        val edge = frame(effect.period + effect.duration / 2)
        assertEquals(1, edge.flipFace)
        assertEquals(-90f, edge.flipAngle, 0f)
        val back = frame(effect.period + effect.duration)
        assertEquals(1, back.flipFace)
        assertEquals(0f, back.flipAngle, 0f)
        assertFalse(back.isTransitioning)
        assertEquals(0, frame(2 * effect.period + effect.duration).flipFace)
    }

    @Test fun peekSlidesInAndOutWithinViewportAtDifferentHeights() {
        val effect = HistoricalEffect.PEEK
        for (height in listOf(60f, 120f, 240f)) {
            val playback = HistoricalPlayback(0)
            fun frame(at: Long) = playback.sample(effect, 2, at)
            assertFalse(frame(0).isTransitioning)
            assertEquals(-height, frame(effect.period).peekOffset(height), 0f)
            assertEquals(-height / 2, frame(effect.period + effect.duration / 2).peekOffset(height), 0f)
            assertEquals(0f, frame(effect.period + effect.duration).peekOffset(height), 0f)
            assertEquals(-height / 2, frame(2 * effect.period + effect.duration / 2).peekOffset(height), 0f)
            assertEquals(-height, frame(2 * effect.period + effect.duration).peekOffset(height), 0f)
        }
    }

    @Test fun calendarCyclesDistinctVisibleEventsWithoutRetainingOldContent() {
        val date = Instant.parse("2026-11-23T09:00:00Z")
        val first = Appointment("Reunião", date, date.plusSeconds(60), false)
        val second = first.copy(title = "Consulta", start = date.plusSeconds(120))
        val third = first.copy(start = date.plusSeconds(3600))
        assertEquals(listOf(first, second), cycleAppointments(listOf(first, first, second, third), false))
        val items = cycleAppointments(listOf(first, first, second, third), true)
        assertEquals(listOf(first, second, third), items)
        val effect = HistoricalEffect.CYCLE
        val playback = HistoricalPlayback(0)
        assertEquals(0, playback.sample(effect, items.size, 0).current)
        for (step in 1..3) {
            val middle = playback.sample(effect, items.size, step * effect.period + effect.duration / 2)
            assertEquals((step - 1) % 3, middle.previous)
            assertEquals(step % 3, middle.current)
            assertEquals(-20f to 20f, middle.cycleOffsets(40f))
        }
        assertEquals(HistoricalFrame(), playback.sample(effect, 1, 30_000))
        assertEquals(1, playback.sample(effect, 3, 30_100).current)
    }

    @Test fun playbackUsesVisibleTimeAndIndependentFirstDeadlines() {
        val fast = HistoricalPlayback(0)
        val staggered = HistoricalPlayback(750)
        val effect = HistoricalEffect.FLIP
        fast.sample(effect, 2, 0)
        staggered.sample(effect, 2, 0)
        val during = effect.period + 100
        val frame = fast.sample(effect, 2, during)
        assertTrue(frame.isTransitioning)
        assertFalse(staggered.sample(effect, 2, during).isTransitioning)
        val clock = VisibleTileClock(0)
        clock.setVisible(true, 0)
        clock.setVisible(false, during)
        assertEquals(during, clock.elapsed(during + 20_000))
        clock.setVisible(true, during + 20_000)
        assertEquals(frame, fast.sample(effect, 2, clock.elapsed(during + 20_000)))
        assertEquals(during + 32, clock.elapsed(during + 20_032))
        assertEquals(HistoricalFrame(), fast.sample(effect, 0, during))
    }

    @Test fun reconstructedHomeReusesPhaseByTileId() {
        val states = mutableMapOf<String, TileVisualState>()
        fun bind() = states.getOrPut("personas") { TileVisualState("personas") }
        val old = bind()
        val effect = HistoricalEffect.CYCLE
        old.clock.setVisible(true, 0)
        old.historical.sample(effect, 3, 0)
        val sampleAt = effect.period + old.periodOffset +
            Math.floorMod("personas".hashCode(), 1_200) + 120
        val frame = old.historical.sample(effect, 3, old.clock.elapsed(sampleAt))
        assertTrue(frame.isTransitioning)
        // A–Z removes visual work. Rebinding uses the same state and the same permitted data.
        old.clock.setVisible(false, sampleAt)
        val rebound = bind()
        rebound.clock.setVisible(true, sampleAt + 20_000)
        assertEquals(frame, rebound.historical.sample(effect, 3, rebound.clock.elapsed(sampleAt + 20_000)))
        assertTrue(old === rebound)
        assertEquals(HistoricalFrame(), rebound.historical.sample(effect, 0, rebound.clock.elapsed(sampleAt + 20_000)))
    }

    @Test fun ongoingCadenceCanDifferAfterTheFirstTransition() {
        val effect = HistoricalEffect.FLIP
        val fast = HistoricalPlayback(0, 0)
        val slow = HistoricalPlayback(0, 800)
        fast.sample(effect, 2, 0)
        slow.sample(effect, 2, 0)
        val at = 2 * effect.period + 100
        assertTrue(fast.sample(effect, 2, at).isTransitioning)
        assertFalse(slow.sample(effect, 2, at).isTransitioning)
        assertEquals(1, slow.sample(effect, 2, at).current)
    }

    @Test fun decorativeRoundsIncludeAllEffectsWithoutConsecutiveRepeats() {
        for (id in listOf("a", "b", "c", "mail", "drive", "app-123")) {
            val playback = AppDecorationPlayback(id)
            playback.sample(true, 0)
            val effects = (0..59).map { step ->
                val at = playback.firstDelay + step * playback.period
                val (effect, frame) = checkNotNull(playback.sample(true, at))
                assertTrue(frame.isTransitioning)
                assertEquals(step % 2, frame.previous)
                assertEquals(1 - step % 2, frame.current)
                effect
            }
            assertTrue(effects.zipWithNext().all { (a, b) -> a != b })
            assertTrue(effects.chunked(3).all { it.toSet() == HistoricalEffect.entries.toSet() })
        }
    }

    @Test fun notificationPriorityFreezesTheDecorativeSequence() {
        val app = AppDecorationPlayback("app-1")
        val other = AppDecorationPlayback("app-2")
        app.sample(true, 0)
        assertTrue(app.firstDelay != other.firstDelay)
        val during = app.firstDelay + 100
        val frame = app.sample(true, during)
        assertNull(app.sample(false, during))
        assertNull(app.sample(false, during + 90_000))
        assertEquals(frame, app.sample(true, during + 90_000))
    }

    @Test fun simultaneousTransitionsHaveThreeSlotsAndDeferredTimeDoesNotJump() {
        val budget = TileAnimationBudget()
        repeat(3) { assertTrue(budget.admit()) }
        assertFalse(budget.admit())
        val waiting = VisibleTileClock(7_000)
        waiting.setVisible(false, 200)
        budget.reset()
        assertTrue(budget.admit())
        waiting.setVisible(true, 280)
        assertEquals(7_000L, waiting.elapsed(280))
        assertEquals(7_016L, waiting.elapsed(296))
    }

    @Test fun editingOrReducedMotionSuspendPlaybackAndResumeAtTheSameFrame() {
        val clock = VisibleTileClock(0)
        val effect = HistoricalEffect.FLIP
        val playback = HistoricalPlayback(0)
        clock.setVisible(true, 0)
        playback.sample(effect, 2, clock.elapsed(0))
        val now = effect.period + 200
        val frame = playback.sample(effect, 2, clock.elapsed(now))
        assertTrue(frame.isTransitioning)
        assertFalse(RenderPolicy.shouldAnimate(true, true, true, true))
        clock.setVisible(false, now)
        assertFalse(RenderPolicy.shouldAnimate(true, false, true, false))
        assertFalse(RenderPolicy.shouldAnimate(false, false, true, true))
        assertFalse(RenderPolicy.shouldAnimate(true, false, false, true))
        assertTrue(RenderPolicy.shouldAnimate(true, false, true, true))
        clock.setVisible(true, now + 5_000)
        assertEquals(frame, playback.sample(effect, 2, clock.elapsed(now + 5_000)))
    }

    @Test fun decorativePlaybackAlternatesBetweenIconAndTitleAndKeepsTileSettings() {
        val tile = Tile(id = "b", kind = Kind.APP, title = "Drive", size = Size.SMALL,
            cell = Cell(2, 4), app = "0|drive/.Main", color = 0xffe3c800.toInt(), image = "content://photo")
        val encoded = TileCodec.encode(listOf(tile))
        val state = TileVisualState(tile.id)
        val playback = state.decorative
        assertEquals(0, playback.sample(true, 0)?.second?.current)
        val first = playback.firstDelay
        assertEquals(1, playback.sample(true, first + 560)?.second?.current)
        assertEquals(0, playback.sample(true, first + playback.period + 560)?.second?.current)
        assertEquals(tile, TileCodec.decode(encoded).single())
    }

    @Test fun peekUsesOnlyExistingNonblankSummariesFromMatchingProfile() {
        val notices = listOf(Notice("mail", 9, "Outro perfil"), Notice("mail", 0, null),
            Notice("chat", 0, "Outro app"), Notice("mail", 0, " "),
            Notice("mail", 0, "Assunto público"), Notice("mail", 0, "Assunto público"),
            Notice("mail", 0, "Segundo assunto"))
        assertEquals("Assunto público", publicTileSummary(notices, "mail", 0))
        assertEquals("Segundo assunto", publicTileSummary(notices, "mail", 0, "Assunto público"))
        assertNull(publicTileSummary(notices, "mail", 12))
        assertNull(publicTileSummary(listOf(Notice("mail", 0, null)), "mail", 0))
    }
}
