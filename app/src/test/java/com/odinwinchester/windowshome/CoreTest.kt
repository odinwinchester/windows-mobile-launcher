package com.odinwinchester.windowshome

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class CoreTest {
    private fun app(key: String) = Tile(kind = Kind.APP, app = key, title = "App $key")

    @Test fun persistedBoardRoundTripsAndRejectsDuplicates() {
        val tile = app("a").copy(color = 23, image = "content://selection/a")
        val grid = TileGrid.place(emptyList(), tile)
        assertEquals(grid, TileCodec.decode(TileCodec.encode(grid)))
        assertTrue(runCatching { TileCodec.decode(TileCodec.encode(listOf(tile, tile))) }.isFailure)
    }

    @Test fun resizeAndCollisionPreserveNeighborsAndIds() {
        val a = app("a")
        val b = app("b")
        val grid = TileGrid.place(TileGrid.place(emptyList(), a), b)
        val resized = TileGrid.place(grid, grid.first().copy(size = Size.LARGE), Cell(1, 0))
        assertEquals(grid[1], resized[1])
        assertEquals(grid.map(Tile::id), resized.map(Tile::id))
        assertEquals(Size.LARGE, resized.first().size)
        assertTrue(resized.all { TileGrid.fits(resized, it, it.cell) })
    }

    @Test fun moveToOccupiedCellFindsSpace() {
        val grid = TileGrid.place(TileGrid.place(emptyList(), app("a")), app("b"))
        val changed = TileGrid.place(grid, grid[0], grid[1].cell)
        assertNotEquals(changed[0].cell, changed[1].cell)
        assertTrue(changed.all { TileGrid.fits(changed, it, it.cell) })
    }

    @Test fun groupingAndRemovingPreserveApps() {
        val grid = TileGrid.place(TileGrid.place(emptyList(), app("a")), app("b"))
        val folder = TileGrid.group(grid, grid[0], grid[1])
        assertEquals(setOf("a", "b"), folder.single().children.map(FolderApp::key).toSet())
        assertEquals(folder, TileCodec.decode(TileCodec.encode(folder)))
        val restored = TileGrid.removeFromFolder(folder, folder.single(), "a")
        assertEquals(setOf("a", "b"), restored.map { it.app }.toSet())
    }

    @Test fun horizontalNavigationRespectsDiagonalAndDirection() {
        assertEquals(Page.APPS, Navigation.swipe(Page.HOME, -90f, 15f, 46f))
        assertEquals(Page.HOME, Navigation.swipe(Page.APPS, 105f, 5f, 46f))
        assertEquals(Page.HOME, Navigation.swipe(Page.HOME, -100f, 90f, 46f))
        assertEquals(Page.APPS, Navigation.swipe(Page.APPS, 40f, 0f, 46f))
    }

    @Test fun searchFoldsAccentsAndFindsSections() {
        assertEquals(listOf("Água"), AppSearch.filter(listOf("Relógio", "Água"), " agua ") { it })
        assertEquals("A", AppSearch.section("Água"))
        assertEquals("#", AppSearch.section("123"))
    }

    @Test fun frameWaitsThenInterpolatesAndCompletes() {
        val schedule = TileSchedule(0, 0, spread = 0)
        fun frame(time: Long) = schedule.sample(time, 8_000, 1_000, Int.MAX_VALUE)
        assertEquals(0, frame(7_999).current)
        assertEquals(1f, frame(7_999).progress, 0f)
        assertEquals(1, frame(8_000).current)
        assertEquals(0f, frame(8_000).progress, 0f)
        assertEquals(.5f, frame(8_500).progress, 0f)
        assertEquals(1f, frame(9_000).progress, 0f)
    }

    @Test fun portraitMovementLeavesOtherRowsAndColumnsStable() {
        val board = PortraitBoard(3, 3, 12)
        val initial = board.slots(1f)
        board.advance(1)
        val middle = board.slots(.5f)
        assertEquals(initial.filter { it.row != 0f }, middle.filter { it.row != 0f })
        assertEquals(10, middle.size)
        val complete = board.slots(1f)
        board.advance(2)
        assertEquals(complete.filter { it.column != 1f }, board.slots(.5f).filter { it.column != 1f })
    }

    @Test fun accessibilityAndLifecycleSuppressAnimation() {
        assertFalse(RenderPolicy.shouldAnimate(false, false, true, true))
        assertFalse(RenderPolicy.shouldAnimate(true, true, true, true))
        assertFalse(RenderPolicy.shouldAnimate(true, false, false, true))
        assertFalse(RenderPolicy.shouldAnimate(true, false, true, false))
        assertTrue(RenderPolicy.shouldAnimate(true, false, true, true))
    }

    @Test fun missingDataAndPermissionStatesDiffer() {
        for (kind in listOf(Kind.PEOPLE, Kind.CALENDAR, Kind.NOTIFICATIONS)) {
            assertNotEquals(TilePresentation.emptyMessage(kind, false), TilePresentation.emptyMessage(kind, true))
        }
        assertEquals("Escolher fotos", TilePresentation.emptyMessage(Kind.PHOTOS, false))
    }

    @Test fun clockAndCalendarHandleMinuteAndZoneChanges() {
        assertEquals(1L, TileTime.untilNextMinute(119_999L))
        assertEquals(60_000L, TileTime.untilNextMinute(120_000L))
        val instant = Instant.parse("2026-11-22T01:00:00Z")
        val utc = ZonedDateTime.ofInstant(instant, ZoneId.of("UTC"))
        val west = utc.withZoneSameInstant(ZoneId.of("America/Sao_Paulo"))
        assertNotEquals(TileTime.date(utc), TileTime.date(west))
        assertFalse(TileTime.isUpcoming(instant, instant))
        assertTrue(TileTime.isUpcoming(instant.plusSeconds(1), instant))
    }

    @Test fun weatherParsesRealContractAndRetriesAfterFailure() {
        val raw = """{"current":{"temperature_2m":24.7,"weather_code":2},"daily":{"temperature_2m_min":[17.2],"temperature_2m_max":[29.3]}}"""
        val result = WeatherRules.parse(raw, 0)
        assertEquals(Forecast(25, 2, 17, 29, 0), result)
        assertTrue(runCatching { WeatherRules.parse("{}", 0) }.isFailure)
        assertFalse(WeatherRules.isStale(result, WeatherRules.retry))
        assertTrue(WeatherRules.isStale(result, WeatherRules.period))
        assertEquals(WeatherRules.retry + 1000L, WeatherRules.next(1000, false))
        assertEquals(WeatherRules.period + 1000L, WeatherRules.next(1000, true))
    }

    @Test fun weatherKeepsCacheAcrossOutageAndRecovers() {
        val initial = Forecast(15, 2, 10, 20, 0)
        val lost = ForecastCycle(initial).finish(null, 200)
        assertEquals(initial, lost.value)
        assertTrue(lost.failed)
        assertEquals(200 + WeatherRules.retry, lost.next)
        val fresh = initial.copy(temperature = 17, fetched = lost.next)
        assertEquals(ForecastCycle(fresh, false, lost.next + WeatherRules.period), lost.finish(fresh, lost.next))
    }
}
