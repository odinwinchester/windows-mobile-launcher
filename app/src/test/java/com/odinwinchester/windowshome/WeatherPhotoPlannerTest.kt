package com.odinwinchester.windowshome

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherPhotoPlannerTest {
    @Test fun groupsHourlyForecastByConditionAndDayPeriod() {
        val raw = """{
          "timezone":"UTC",
          "hourly":{
            "time":["2026-12-06T10:00","2026-12-06T11:00","2026-12-06T12:00","2026-12-06T13:00","2026-12-06T14:00","2026-12-06T15:00"],
            "weather_code":[0,0,61,61,61,3]
          }
        }"""
        val result = WeatherPhotoPlanner.plan(raw, Instant.parse("2026-12-06T10:30:00Z"))
        assertEquals(3, result.size)
        assertEquals("rain_day", result.first().category)
        assertEquals(3, result.first().occurrences)
        assertEquals(listOf("rain_day_1", "rain_day_2"), result.first().imageKeys)
        assertTrue(result.all { it.imageKeys.size == 2 })
    }

    @Test fun alwaysPreparesCurrentWeatherFamilyBeforeMoreFrequentForecastFamilies() {
        val raw = """{
          "timezone":"UTC",
          "current":{"weather_code":0},
          "hourly":{
            "time":["2026-12-06T10:00","2026-12-06T11:00","2026-12-06T12:00","2026-12-06T13:00"],
            "weather_code":[61,61,61,3]
          }
        }"""
        val result = WeatherPhotoPlanner.plan(raw, Instant.parse("2026-12-06T10:00:00Z"))
        assertEquals("clear_day", result.first().category)
        assertEquals("rain_day", result[1].category)
    }

    @Test fun ignoresHoursOutsideTheNextTwentyFourHours() {
        val raw = """{
          "timezone":"UTC",
          "hourly":{
            "time":["2026-12-06T09:00","2026-12-06T11:00","2026-12-07T10:00","2026-12-07T11:00"],
            "weather_code":[0,61,61,95]
          }
        }"""
        val result = WeatherPhotoPlanner.plan(raw, Instant.parse("2026-12-06T10:00:00Z"))
        assertEquals(1, result.size)
        assertEquals("rain_day", result.single().category)
        assertEquals(1, result.single().occurrences)
    }

    @Test fun limitsPlanToFourMostFrequentConditionPeriods() {
        val raw = """{
          "timezone":"UTC",
          "hourly":{
            "time":["2026-12-06T10:00","2026-12-06T11:00","2026-12-06T12:00","2026-12-06T13:00","2026-12-06T14:00"],
            "weather_code":[0,45,61,71,95]
          }
        }"""
        val result = WeatherPhotoPlanner.plan(raw, Instant.parse("2026-12-06T10:00:00Z"))
        assertEquals(4, result.size)
    }
}
