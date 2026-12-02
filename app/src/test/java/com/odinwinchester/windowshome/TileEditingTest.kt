package com.odinwinchester.windowshome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TileEditingTest {
    @Test fun dragAccountsForAnchorAndReachesBothHorizontalCorners() {
        for (size in Size.entries) {
            assertEquals(Cell(0, 0), tileDestination(-.1f, -.1f, .9f, .9f, size))
            assertEquals(Cell(6 - size.width, 0), tileDestination(6f, -.1f, .1f, .9f, size))
            assertEquals(Cell(0, 10), tileDestination(-.1f, 10.1f, .9f, 0f, size))
            assertEquals(Cell(6 - size.width, 10), tileDestination(6f, 10.1f, .1f, 0f, size))
        }
    }

    @Test fun resizeUsesSupportedSizesAndDoesNotCrossTheGridEdge() {
        assertEquals(Size.WIDE, nearestTileSize(3.8f, 2.1f, 6))
        assertEquals(Size.LARGE, nearestTileSize(4f, 4f, 4))
        assertEquals(Size.SMALL, nearestTileSize(4f, 4f, 1))
        assertEquals(Size.MEDIUM_WIDE, nearestTileSize(3f, 2f, 6))
        assertEquals(Size.MEDIUM_LARGE, nearestTileSize(3f, 3f, 6))
        assertEquals(Size.FULL_WIDE, nearestTileSize(6f, 2f, 6))
        assertEquals(Size.FULL_LARGE, nearestTileSize(6f, 3f, 6))
    }

    @Test fun addedLumiaSizesFitTheSixColumnGrid() {
        val added = listOf(Size.MEDIUM_WIDE, Size.MEDIUM_LARGE, Size.FULL_WIDE, Size.FULL_LARGE)
        assertEquals(listOf("3×2", "3×3", "6×2", "6×3"), added.map(Size::label))
        for (size in added) {
            val tile = Tile(kind = Kind.APP, size = size)
            val placed = TileGrid.place(emptyList(), tile)
            assertEquals(1, placed.size)
            assertTrue(TileGrid.fits(placed, placed.single(), placed.single().cell))
            assertEquals(placed, TileCodec.decode(TileCodec.encode(placed)))
        }
    }

    @Test fun controlsStayInViewportAndKeepSmallTilesGrabbable() {
        assertEquals(50, floatingControlsTop(0, 50, 600, 48))
        assertEquals(102, floatingControlsTop(150, 50, 600, 48))
        assertEquals(552, floatingControlsTop(700, 50, 600, 48))
    }

    @Test fun onlyAValidDropMutatesTheBoard() {
        val a = Tile(kind = Kind.APP, cell = Cell(0, 0))
        val b = Tile(kind = Kind.PEOPLE, cell = Cell(4, 0))
        val tiles = listOf(a, b)
        assertEquals(tiles, settleTileEdit(tiles, a, b.cell))
        val moved = settleTileEdit(tiles, a, Cell(0, 2))
        assertEquals(listOf(a.copy(cell = Cell(0, 2)), b), moved)
        assertEquals(moved, TileCodec.decode(TileCodec.encode(moved)))
    }
}
