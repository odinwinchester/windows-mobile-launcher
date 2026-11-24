package com.odinwinchester.windowshome

import android.graphics.Canvas
import android.graphics.Point
import android.view.View
import kotlin.math.roundToInt

internal data class TileDrag(val id: String, val anchorX: Float, val anchorY: Float, val resizing: Boolean = false)

internal class TileDragShadow(private val tile: View, private val x: Float, private val y: Float) :
    View.DragShadowBuilder(tile) {
    override fun onProvideShadowMetrics(size: Point, touch: Point) {
        size.set(tile.width.coerceAtLeast(1), tile.height.coerceAtLeast(1))
        touch.set((size.x * x).roundToInt().coerceIn(0, size.x - 1),
            (size.y * y).roundToInt().coerceIn(0, size.y - 1))
    }
}

internal class EmptyDragShadow : View.DragShadowBuilder() {
    override fun onProvideShadowMetrics(size: Point, touch: Point) {
        size.set(1, 1)
        touch.set(0, 0)
    }

    override fun onDrawShadow(canvas: Canvas) = Unit
}

internal fun tileDestination(x: Float, y: Float, anchorX: Float, anchorY: Float, size: Size): Cell =
    Cell((x - anchorX * size.width).roundToInt().coerceIn(0, TileGrid.columns - size.width),
        (y - anchorY * size.height).roundToInt().coerceIn(0, 10000))

internal fun nearestTileSize(width: Float, height: Float, available: Int): Size =
    Size.entries.filter { it.width <= available }.minByOrNull {
        val dx = it.width - width
        val dy = it.height - height
        dx * dx + dy * dy
    } ?: Size.SMALL

internal fun settleTileEdit(tiles: List<Tile>, tile: Tile, cell: Cell): List<Tile> {
    if (tiles.none { it.id == tile.id } || !TileGrid.fits(tiles, tile, cell)) return tiles
    return tiles.map { if (it.id == tile.id) tile.copy(cell = cell) else it }
}

internal fun floatingControlsTop(tileTop: Int, tileHeight: Int, viewport: Int, controlsHeight: Int): Int {
    val best = if (tileTop >= controlsHeight) tileTop - controlsHeight else tileTop + tileHeight
    return best.coerceIn(0, (viewport - controlsHeight).coerceAtLeast(0))
}
