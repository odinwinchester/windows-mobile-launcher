package com.odinwinchester.windowshome

import org.junit.Assert.assertEquals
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

    @Test fun buildsExternalPhotoQueriesFromWeatherAndDayPeriod() {
        assertEquals("sunny sky morning photography", WeatherPhotoRules.searchQuery("clear_morning"))
        assertEquals("rainy landscape sunset photography", WeatherPhotoRules.searchQuery("rain_sunset"))
        assertEquals("thunderstorm sky night photography", WeatherPhotoRules.searchQuery("storm_night"))
    }

}
