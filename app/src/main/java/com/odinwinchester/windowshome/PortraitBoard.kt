package com.odinwinchester.windowshome

import kotlin.random.Random
import kotlin.math.roundToInt

internal data class PeopleGrid(val columns: Int, val rows: Int) {
    val cells get() = columns * rows
}

internal fun peopleGrid(size: Size, hasPortraits: Boolean): PeopleGrid = when {
    size == Size.SMALL -> PeopleGrid(2, 2)
    hasPortraits -> PeopleGrid(size.width + 1, size.height + 1)
    else -> PeopleGrid(4, 4)
}

internal object PeopleMotion {
    const val duration = 680L

    fun period(offset: Long) = 1_550L + offset / 3

    fun settled(frame: TileFrame) = if (frame.progress < 1f)
        TileFrame((frame.index - 1).coerceAtLeast(0), 1f) else frame
}

/** Shuffled cell order is stable across reconstruction. Each step changes one cell. */
internal class PortraitBoard(cells: Int, seed: Int) {
    private val ranks = IntArray(cells).apply {
        (0 until cells).shuffled(Random(seed)).forEachIndexed { rank, cell -> this[cell] = rank }
    }

    fun changes(cell: Int, step: Int): Int =
        (step + ranks.size - 1 - ranks[cell]) / ranks.size

    fun changing(cell: Int, step: Int): Boolean =
        step > 0 && (step - 1) % ranks.size == ranks[cell]

    fun portrait(cell: Int, step: Int, count: Int): Int = (cell + changes(cell, step)) % count

    fun shade(cell: Int, step: Int): Int =
        14 + cell % 4 * 8 + changes(cell, step) % 2 * 64

    fun shade(cell: Int, frame: TileFrame): Int {
        val current = shade(cell, frame.index)
        if (frame.progress >= 1f || !changing(cell, frame.index)) return current
        val previous = shade(cell, frame.index - 1)
        return (previous + (current - previous) * frame.progress).roundToInt()
    }
}
