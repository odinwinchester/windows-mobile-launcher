package com.odinwinchester.windowshome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherPhotoRulesTest {
    @Test fun mapsOpenMeteoCodesToPhotoFamilies() {
        assertEquals("clear", WeatherPhotoRules.category(0))
        assertEquals("partly", WeatherPhotoRules.category(2))
        assertEquals("cloudy", WeatherPhotoRules.category(3))
        assertEquals("fog", WeatherPhotoRules.category(45))
        assertEquals("rain", WeatherPhotoRules.category(61))
        assertEquals("snow", WeatherPhotoRules.category(71))
        assertEquals("storm", WeatherPhotoRules.category(95))
    }

    @Test fun mapsLocalDayIntoFourPhotoPeriods() {
        assertEquals("night", WeatherPhotoRules.period(4))
        assertEquals("morning", WeatherPhotoRules.period(7))
        assertEquals("day", WeatherPhotoRules.period(13))
        assertEquals("sunset", WeatherPhotoRules.period(18))
        assertEquals("night", WeatherPhotoRules.period(22))
    }

    @Test fun recentImagesAreSkippedWhenAlternativesExist() {
        val order = WeatherPhotoRules.candidateOrder("2026-12-05:morning:clear", (1..8).map { "weather_clear_%02d".format(it) }, listOf("weather_clear_01", "weather_clear_02"))
        assertEquals(6, order.size)
        assertTrue(order.none { it == "weather_clear_01" || it == "weather_clear_02" })
    }

    @Test fun rotationFallsBackOnlyWhenEveryImageWasRecentlyUsed() {
        val order = WeatherPhotoRules.candidateOrder("slot", listOf("weather_clear_01", "weather_clear_02"), listOf("weather_clear_01", "weather_clear_02"))
        assertEquals(2, order.size)
    }
}
