package com.odinwinchester.windowshome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedPhotoGeometryTest {
    @Test
    fun mapsDifferentTileSizesIntoOneBoardCoordinateSpace() {
        val first = Tile(
            id = "first",
            kind = Kind.APP,
            size = Size.MEDIUM,
            cell = Cell(0, 0)
        )
        val second = Tile(
            id = "second",
            kind = Kind.CLOCK,
            size = Size.WIDE,
            cell = Cell(2, 1)
        )

        val windows = SharedPhotoGeometry.windows(
            tiles = listOf(first, second),
            stride = 100,
            inset = 12,
            gap = 5
        )

        assertEquals(
            listOf(
                SharedPhotoWindow(12f, 0f, 207f, 195f),
                SharedPhotoWindow(212f, 100f, 607f, 295f)
            ),
            windows
        )
    }

    @Test
    fun preservesExactApertureGeometryForEverySupportedTileSize() {
        val stride = 120
        val gap = 6
        val tiles = Size.entries.mapIndexed { index, size ->
            Tile(
                id = "size-$index",
                kind = Kind.APP,
                size = size,
                cell = Cell(0, index * 4)
            )
        }

        val windows = SharedPhotoGeometry.windows(
            tiles = tiles,
            stride = stride,
            inset = 12,
            gap = gap
        )

        assertEquals(Size.entries.size, windows.size)
        windows.zip(tiles).forEach { (window, tile) ->
            assertEquals(tile.size.width * stride - gap, (window.right - window.left).toInt())
            assertEquals(tile.size.height * stride - gap, (window.bottom - window.top).toInt())
        }
    }

    @Test
    fun excludesAndroidWidgetTilesFromPhotoApertures() {
        val normal = Tile(id = "normal", kind = Kind.APP, size = Size.SMALL, cell = Cell(0, 0))
        val widget = Tile(id = "widget", kind = Kind.CLOCK, size = Size.SMALL, cell = Cell(1, 0))

        val windows = SharedPhotoGeometry.windows(
            tiles = listOf(normal, widget),
            stride = 80,
            inset = 10,
            gap = 4,
            excludedTileIds = setOf("widget")
        )

        assertEquals(1, windows.size)
        assertEquals(SharedPhotoWindow(10f, 0f, 86f, 76f), windows.single())
    }

    @Test
    fun offsetsAperturesByScrollWithoutChangingTheirBoardCoordinates() {
        val tile = Tile(id = "moving", kind = Kind.APP, size = Size.MEDIUM, cell = Cell(0, 3))
        val windows = SharedPhotoGeometry.windows(
            tiles = listOf(tile), stride = 100, inset = 12, gap = 5, verticalOffset = 250
        )
        assertEquals(SharedPhotoWindow(12f, 50f, 207f, 245f), windows.single())
    }

    @Test
    fun ignoresInvalidStrideAndNonPositiveWindows() {
        val tile = Tile(id = "tile", kind = Kind.APP, cell = Cell(0, 0))

        assertTrue(SharedPhotoGeometry.windows(listOf(tile), 0, 10, 4).isEmpty())
        assertTrue(SharedPhotoGeometry.windows(listOf(tile), 10, 10, 30).isEmpty())
    }
}
