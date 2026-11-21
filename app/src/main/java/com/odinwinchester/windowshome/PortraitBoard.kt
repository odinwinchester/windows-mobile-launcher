package com.odinwinchester.windowshome

data class PortraitSlot(val portrait: Int, val column: Float, val row: Float)

class PortraitBoard(private val columns: Int, private val rows: Int, private val count: Int, index: Int = 0) {
    private val board = IntArray(columns * rows) { it % count }
    private var incoming = board.size % count
    private var current = index
    private var lane = -1
    private var horizontal = false
    private var outgoing = 0

    fun advance(target: Int) {
        if (target <= current) return
        // Intermediate frames are already elapsed after a suspended clock jump.
        current = target
        horizontal = target % 2 == 1
        lane = (target / 2) % if (horizontal) rows else columns
        val start = if (horizontal) lane * columns else lane
        val stride = if (horizontal) 1 else columns
        val length = if (horizontal) columns else rows
        outgoing = board[start + (length - 1) * stride]
        for (i in length - 1 downTo 1) board[start + i * stride] = board[start + (i - 1) * stride]
        board[start] = incoming
        incoming = (incoming + 1) % count
    }

    fun slots(progress: Float): List<PortraitSlot> = buildList {
        val shift = if (lane < 0) 0f else 1f - progress
        for (r in 0 until rows) for (c in 0 until columns) {
            add(PortraitSlot(board[r * columns + c],
                c - if (horizontal && r == lane) shift else 0f,
                r - if (!horizontal && c == lane) shift else 0f))
        }
        if (shift > 0) add(
            if (horizontal) PortraitSlot(outgoing, columns - shift, lane.toFloat())
            else PortraitSlot(outgoing, lane.toFloat(), rows - shift)
        )
    }
}
