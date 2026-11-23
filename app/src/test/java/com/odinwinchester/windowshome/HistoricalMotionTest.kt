package com.odinwinchester.windowshome

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoricalMotionTest {
    @Test fun flipSwitchesContentAtTheEdgeWithoutMirroringAndReturns() {
        val playback = TileSchedule(0, 0, spread = 0)
        val effect = HistoricalEffect.FLIP
        fun frame(at: Long) = playback.sample(at, effect.period, effect.duration, 2)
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
        val playback = TileSchedule(0, 0, spread = 0)
        fun frame(at: Long) = playback.sample(at, effect.period, effect.duration, 2)
        assertFalse(frame(0).isTransitioning)
        for (height in listOf(60f, 120f, 240f)) {
            assertEquals(-height, frame(effect.period).peekOffset(height), 0f)
            assertEquals(-height / 2, frame(effect.period + effect.duration / 2).peekOffset(height), 0f)
            assertEquals(0f, frame(effect.period + effect.duration).peekOffset(height), 0f)
            assertEquals(-height / 2, frame(2 * effect.period + effect.duration / 2).peekOffset(height), 0f)
            assertEquals(-height, frame(2 * effect.period + effect.duration).peekOffset(height), 0f)
        }
    }

    @Test fun calendarCyclesDistinctVisibleEventsAndKeepsPhaseAsDataChanges() {
        val date = Instant.parse("2026-11-23T09:00:00Z")
        val first = Appointment("Reunião", date, date.plusSeconds(60), false)
        val second = first.copy(title = "Consulta", start = date.plusSeconds(120))
        val third = first.copy(start = date.plusSeconds(3600))
        assertEquals(listOf(first, second), cycleAppointments(listOf(first, first, second, third), false))
        val items = cycleAppointments(listOf(first, first, second, third), true)
        assertEquals(listOf(first, second, third), items)
        val effect = HistoricalEffect.CYCLE
        val playback = TileSchedule(0, 0, spread = 0)
        assertEquals(0, playback.sample(0, effect.period, effect.duration, items.size).current)
        for (step in 1..3) {
            val middle = playback.sample(step * effect.period + effect.duration / 2, effect.period, effect.duration, items.size)
            assertEquals((step - 1) % 3, middle.previous)
            assertEquals(step % 3, middle.current)
            assertEquals(-20f to 20f, middle.cycleOffsets(40f))
        }
        assertEquals(HistoricalFrame(), playback.sample(30_000, effect.period, effect.duration, 1))
        val before = playback.sample(30_100, effect.period, effect.duration, items.size)
        val replacement = cycleAppointments(listOf(second, third, first), true)
        assertEquals(before, playback.sample(30_100, effect.period, effect.duration, replacement.size))
        assertEquals(1, before.current)
    }

    @Test fun rebuiltTileRestoresPhaseAndAdvancesOverSkippedFrames() {
        val schedule = TileSchedule(4_000, "settings".hashCode())
        val effect = HistoricalEffect.PEEK
        fun sample(clock: TileSchedule, now: Long) = clock.sample(now, effect.period, effect.duration, 2)
        val start = sample(schedule, 4_000)
        val halfway = 4_000 + start.wait + effect.duration / 2
        assertTrue(sample(schedule, halfway).isTransitioning)
        val rebuilt = TileSchedule(schedule.startedAt, "settings".hashCode())
        assertEquals(sample(schedule, halfway), sample(rebuilt, halfway))
        assertEquals(sample(schedule, halfway + 30_000), sample(rebuilt, halfway + 30_000))
        assertFalse(sample(rebuilt, halfway + 30_000).isTransitioning)
    }

    @Test fun independentDeadlinesVaryAcrossTilesAndSuccessiveCycles() {
        val effect = HistoricalEffect.SURFACE
        val a = TileSchedule(0, "discord".hashCode())
        val b = TileSchedule(0, "drive".hashCode())
        fun delay(clock: TileSchedule, time: Long) = clock.sample(time, effect.period, effect.duration, 2).wait
        assertTrue(delay(a, 0) != delay(b, 0))
        var start = delay(a, 0)
        val intervals = (0..5).map {
            val gap = effect.duration + delay(a, start + effect.duration)
            start += gap
            gap
        }
        assertTrue(intervals.toSet().size > 1)
        assertTrue(intervals.all { it in (effect.period - 2_200)..(effect.period + 2_200) })
    }

    @Test fun smallAppsCanMoveTheirFaceWithoutSecondaryContent() {
        for (height in listOf(45f, 100f, 230f)) {
            assertEquals(HistoricalEffect.SURFACE, AppTileMotion.effect(true, false, height))
            assertNull(AppTileMotion.effect(false, false, height))
        }
        assertEquals(HistoricalEffect.SURFACE, AppTileMotion.effect(true, true, 45f))
        assertEquals(HistoricalEffect.PEEK, AppTileMotion.effect(true, true, 100f))

        assertEquals(HistoricalFrame(), TileSchedule(0, 0).sample(9_000, 7_000, 480, 0))
    }

    @Test fun completeSurfaceContractsAndReturnsInsideFixedCell() {
        for ((width, height) in listOf(48f to 48f, 100f to 100f, 208f to 100f, 208f to 208f)) {
            fun map(point: Float, center: Float, scale: Float) = center + (point - center) * scale
            for (progress in listOf(0f, .25f, .5f, .75f, 1f)) {
                val scale = AppTileMotion.surfaceScale(HistoricalFrame(progress = progress))
                val left = map(0f, width / 2, scale)
                val right = map(width, width / 2, scale)
                val top = map(0f, height / 2, scale)
                val bottom = map(height, height / 2, scale)
                assertTrue(left >= 0 && top >= 0 && right <= width && bottom <= height)
                assertEquals(width / 2, (left + right) / 2, .001f)
                assertEquals(height / 2, (top + bottom) / 2, .001f)
                assertEquals(width / height, (right - left) / (bottom - top), .001f)
                if (progress > 0 && progress < 1) assertTrue(left > 0 && top > 0)
                else assertEquals(1f, scale, 0f)
            }
        }
        assertEquals(.86f, AppTileMotion.surfaceScale(HistoricalFrame(progress = .5f)), .001f)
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
