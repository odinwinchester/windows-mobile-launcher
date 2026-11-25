package com.odinwinchester.windowshome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PeopleMotionTest {
    @Test fun onePortraitChangesAndEveryCellGetsItsTurn() {
        for (size in Size.entries) {
            val grid = peopleGrid(size, true)
            val board = PortraitBoard(grid.cells, 14)
            val visited = mutableSetOf<Int>()
            for (step in 1..grid.cells) {
                val changed = (0 until grid.cells).filter {
                    board.portrait(it, step - 1, 5) != board.portrait(it, step, 5)
                }
                val cell = changed.single()
                assertTrue(board.changing(cell, step))
                visited.add(cell)
            }
            assertEquals(grid.cells, visited.size)
            assertTrue((0 until grid.cells).all { board.portrait(it, 64, 1) == 0 })
        }
    }

    @Test fun fallbackUsesSixteenSquaresExceptOnTheSmallTile() {
        for (size in Size.entries) {
            val grid = peopleGrid(size, false)
            assertEquals(if (size == Size.SMALL) PeopleGrid(2, 2) else PeopleGrid(4, 4), grid)
            val board = PortraitBoard(grid.cells, 28)
            assertTrue((0 until grid.cells).map { board.shade(it, 0) }.distinct().size > 1)
            for (step in 1..grid.cells * 2) {
                assertEquals(1, (0 until grid.cells).count { board.shade(it, step - 1) != board.shade(it, step) })
            }
        }
    }

    @Test fun eachIdleTransitionHasVisibleContrastAndOnlyOneCellInterpolates() {
        val board = PortraitBoard(16, 28)
        val period = PeopleMotion.period(0)
        for (step in 1..32) {
            val start = TileMotion.frame(step * period, period, PeopleMotion.duration)
            val middle = TileMotion.frame(step * period + PeopleMotion.duration / 2, period, PeopleMotion.duration)
            val end = TileMotion.frame(step * period + PeopleMotion.duration, period, PeopleMotion.duration)
            val cells = 0 until 16
            val changed = cells.filter { board.shade(it, start) != board.shade(it, end) }.single()
            val from = board.shade(changed, start)
            val to = board.shade(changed, end)
            assertEquals(64, kotlin.math.abs(to - from))
            assertEquals((from + to) / 2, board.shade(changed, middle))
            assertTrue(cells.filter { it != changed }.all { board.shade(it, start) == board.shade(it, middle) })
        }
    }

    @Test fun pauseSettlesTheDisplayAndKeepsProgressForResumption() {
        val state = TileVisualState("People")
        val clock = state.clock
        clock.setVisible(true, 0)
        val now = state.peoplePeriod + PeopleMotion.duration / 2
        val phase = TileMotion.frame(clock.elapsed(now), state.peoplePeriod, PeopleMotion.duration)
        assertEquals(TileFrame(1, .5f), phase)
        assertEquals(TileFrame(0, 1f), PeopleMotion.settled(phase))
        clock.setVisible(false, now)
        clock.setVisible(true, now + 20_000)
        assertEquals(phase, TileMotion.frame(clock.elapsed(now + 20_000), state.peoplePeriod, PeopleMotion.duration))
        assertNotEquals(state.peoplePeriod, TileVisualState("different").peoplePeriod)
    }
}
