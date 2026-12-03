package com.odinwinchester.windowshome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FinalStageZeroTest {
    @Test fun drawerClocksAndSavedClocksUseTheNativePresenterWithoutChangingLayout() {
        for (key in listOf("0|com.android.deskclock/.Main", "11|com.google.android.deskclock/.Clock",
                "0|com.miui.clock/.Main", "0|com.sec.android.app.clockpackage/.Main")) {
            val pinned = Tile(kind = Kind.APP, app = key, size = Size.LARGE,
                cell = Cell(2, 12), color = 0xff123456.toInt(), image = "content://previous")
            val associated = associateClockTile(pinned)
            assertEquals(pinned.copy(kind = Kind.CLOCK), associated)
            assertEquals(associated, associateClockTile(associated))
            assertEquals(associated, TileCodec.decode(TileCodec.encode(listOf(associated))).single())
        }
    }

    @Test fun unrelatedAppsWidgetsAndSpecializedTilesKeepTheirKind() {
        for (key in listOf("0|com.android.calendar/.Main", "0|com.google.android.apps.photos/.Main",
                "0|com.android.contacts/.Main", "0|com.miui.weather2/.Main", "widget:27", "limiar:settings")) {
            val tile = Tile(kind = Kind.APP, app = key)
            assertEquals(tile, associateClockTile(tile))
        }
        for (kind in Kind.entries.filter { it != Kind.APP }) {
            val tile = Tile(kind = kind)
            assertEquals(tile, associateClockTile(tile))
        }
    }

    @Test fun paletteMatchesGlobalChoicesAndRetainsAnExistingCustomColor() {
        val old = 0xff123456.toInt()
        val choices = individualTileColors(old)
        assertEquals("Padrão" to null, choices.first())
        assertEquals(solidTileColors.map { it.argb }, choices.drop(1).dropLast(1).map { it.second })
        assertEquals(old, choices.last().second)
    }

    @Test fun widgetPlacementUsesSupportedDimensionsWithoutSilentlyClipping() {
        fun supported(minWidth: Int, minHeight: Int) = availableWidgetSizes(
            minWidth, minHeight, 0, 0,
            WIDGET_RESIZE_HORIZONTAL or WIDGET_RESIZE_VERTICAL, 50, 5
        )

        assertEquals(Size.MEDIUM_WIDE, supported(120, 80).firstOrNull())
        assertEquals(Size.LARGE, supported(120, 180).firstOrNull())
        assertNull(supported(200, 180).firstOrNull())
    }
}
