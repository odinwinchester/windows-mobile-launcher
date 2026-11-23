package com.odinwinchester.windowshome

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoricalMotionTest {
    @Test fun flipSwitchesContentAtTheEdgeWithoutMirroringAndReturns() {
        val playback = HistoricalPlayback<String>(0)
        val effect = HistoricalEffect.FLIP
        fun frame(at: Long) = playback.sample("18° / 26°", effect, 2, at)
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
        val playback = HistoricalPlayback<String>(0)
        fun frame(at: Long) = playback.sample("Título público", effect, 2, at)
        assertFalse(frame(0).isTransitioning)
        for (height in listOf(60f, 120f, 240f)) {
            assertEquals(-height, frame(effect.period).peekOffset(height), 0f)
            assertEquals(-height / 2, frame(effect.period + effect.duration / 2).peekOffset(height), 0f)
            assertEquals(0f, frame(effect.period + effect.duration).peekOffset(height), 0f)
            assertEquals(-height / 2, frame(2 * effect.period + effect.duration / 2).peekOffset(height), 0f)
            assertEquals(-height, frame(2 * effect.period + effect.duration).peekOffset(height), 0f)
            playback.sample(null, effect, 0, 0)
            frame(0)
        }
    }

    @Test fun calendarCyclesDistinctVisibleEventsAndRestartsAfterReplacement() {
        val date = Instant.parse("2026-11-23T09:00:00Z")
        val first = Appointment("Reunião", date, date.plusSeconds(60), false)
        val second = first.copy(title = "Consulta", start = date.plusSeconds(120))
        val third = first.copy(start = date.plusSeconds(3600))
        assertEquals(listOf(first, second), cycleAppointments(listOf(first, first, second, third), false))
        val items = cycleAppointments(listOf(first, first, second, third), true)
        assertEquals(listOf(first, second, third), items)
        val effect = HistoricalEffect.CYCLE
        val playback = HistoricalPlayback<List<Appointment>>(0)
        assertEquals(0, playback.sample(items, effect, items.size, 0).current)
        for (step in 1..3) {
            val middle = playback.sample(items, effect, items.size, step * effect.period + effect.duration / 2)
            assertEquals((step - 1) % 3, middle.previous)
            assertEquals(step % 3, middle.current)
            assertEquals(-20f to 20f, middle.cycleOffsets(40f))
        }
        assertEquals(HistoricalFrame(), playback.sample(listOf(first), effect, 1, 30_000))
        assertEquals(0, playback.sample(items, effect, 3, 30_100).current)
    }

    @Test fun playbackUsesVisibleTimeAndIndependentFirstDeadlines() {
        val fast = HistoricalPlayback<String>(0)
        val staggered = HistoricalPlayback<String>(750)
        val effect = HistoricalEffect.FLIP
        fast.sample("Previsão disponível", effect, 2, 0)
        staggered.sample("Previsão disponível", effect, 2, 0)
        val during = effect.period + 100
        val frame = fast.sample("Previsão disponível", effect, 2, during)
        assertTrue(frame.isTransitioning)
        assertFalse(staggered.sample("Previsão disponível", effect, 2, during).isTransitioning)
        val clock = VisibleTileClock(0)
        clock.setVisible(true, 0)
        clock.setVisible(false, during)
        assertEquals(during, clock.elapsed(during + 20_000))
        clock.setVisible(true, during + 20_000)
        assertEquals(frame, fast.sample("Previsão disponível", effect, 2, clock.elapsed(during + 20_000)))
        assertEquals(during + 32, clock.elapsed(during + 20_032))
        assertEquals(HistoricalFrame(), fast.sample(null, effect, 0, during))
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
