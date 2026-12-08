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

    @Test fun duplicateWidgetHostIdsAreSanitizedWithoutDuplicatingTheInstance() {
        val first = Tile(kind = Kind.APP, app = "widget:41", title = "Widget A", cell = Cell(0, 0))
        val duplicate = Tile(kind = Kind.APP, app = "widget:41", title = "Widget B", cell = Cell(1, 0))
        val other = Tile(kind = Kind.APP, app = "widget:42", title = "Widget C", cell = Cell(2, 0))

        assertFalse(WidgetIdentity.hasUniqueInstances(listOf(first, duplicate, other)))
        assertEquals(listOf(first, other), WidgetIdentity.uniqueInstances(listOf(first, duplicate, other)))
        assertTrue(WidgetIdentity.hasUniqueInstances(WidgetIdentity.uniqueInstances(listOf(first, duplicate, other))))

        val raw = org.json.JSONArray()
            .put(org.json.JSONObject().put("id", first.id).put("kind", "APP").put("title", first.title)
                .put("size", "SMALL").put("x", 0).put("y", 0).put("app", "widget:41"))
            .put(org.json.JSONObject().put("id", duplicate.id).put("kind", "APP").put("title", duplicate.title)
                .put("size", "SMALL").put("x", 1).put("y", 0).put("app", "widget:41"))
            .put(org.json.JSONObject().put("id", other.id).put("kind", "APP").put("title", other.title)
                .put("size", "SMALL").put("x", 2).put("y", 0).put("app", "widget:42"))
        val decoded = TileCodec.decode(raw.toString())
        assertEquals(listOf("widget:41", "widget:42"), decoded.map(Tile::app))
    }

    @Test fun codecRefusesToPersistTwoTilesWithTheSameWidgetHostId() {
        val first = Tile(kind = Kind.APP, app = "widget:77")
        val duplicate = Tile(kind = Kind.APP, app = "widget:77")
        assertTrue(runCatching { TileCodec.encode(listOf(first, duplicate)) }.isFailure)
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
        assertEquals(TileFrame(0, 1f), TileMotion.frame(7999, 8000, 1000))
        assertEquals(TileFrame(1, 0f), TileMotion.frame(8000, 8000, 1000))
        assertEquals(.5f, TileMotion.frame(8500, 8000, 1000).progress, 0f)
        assertEquals(TileFrame(1, 1f), TileMotion.frame(9000, 8000, 1000))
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

    @Test fun weatherPhotoPlannerKeepsNightRainSeparateFromDayRain() {
        val raw = """{"timezone":"UTC","current":{"weather_code":61,"is_day":0},"hourly":{"time":["2026-12-06T21:00","2026-12-06T22:00","2026-12-07T12:00"],"weather_code":[61,63,61],"is_day":[0,0,1]}}"""
        val plan = WeatherPhotoPlanner.plan(raw, Instant.parse("2026-12-06T21:00:00Z"))
        val nightRain = plan.first { it.category == "rain" && it.imageKeys.first().startsWith("rain_night_") }
        val dayRain = plan.first { it.category == "rain" && it.imageKeys.first().startsWith("rain_day_") }
        assertTrue(nightRain.imageKeys.contains("rain_night_1"))
        assertTrue(dayRain.imageKeys.contains("rain_day_1"))
        assertTrue(WeatherPhotoRules.searchQuery("rain_night_1").contains("night"))
        assertEquals("rain", WeatherPhotoRules.category(61))
        assertEquals("night", WeatherPhotoRules.periodFromKey("rain_night_1"))
        assertEquals("day", WeatherPhotoRules.periodFromKey("rain_day_1"))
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
