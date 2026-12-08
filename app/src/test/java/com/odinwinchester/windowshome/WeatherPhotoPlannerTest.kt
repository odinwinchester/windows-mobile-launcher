package com.odinwinchester.windowshome

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherPhotoPlannerTest {
    @Test fun createsSeparateDayAndNightPoolsForChangingConditions() {
        val raw = """{
          "timezone":"UTC",
          "current":{"weather_code":0,"is_day":1},
          "hourly":{
            "time":["2026-12-06T10:00","2026-12-06T11:00","2026-12-06T18:00","2026-12-06T19:00"],
            "weather_code":[61,61,61,3],
            "is_day":[1,1,0,0]
          }
        }"""
        val result = WeatherPhotoPlanner.plan(raw, Instant.parse("2026-12-06T10:00:00Z"))
        assertTrue(result.any { it.imageKeys == listOf("rain_day_1", "rain_day_2") })
        assertTrue(result.any { it.imageKeys == listOf("rain_night_1", "rain_night_2") })
        assertTrue(result.any { it.imageKeys == listOf("clear_day_1", "clear_day_2") })
    }

    @Test fun limitsEachPeriodToFourConditions() {
        val raw = """{
          "timezone":"UTC",
          "hourly":{
            "time":["2026-12-06T10:00","2026-12-06T11:00","2026-12-06T12:00","2026-12-06T13:00","2026-12-06T14:00","2026-12-06T20:00","2026-12-06T21:00","2026-12-06T22:00","2026-12-06T23:00","2026-12-07T00:00"],
            "weather_code":[0,45,61,71,95,0,45,61,71,95],
            "is_day":[1,1,1,1,1,0,0,0,0,0]
          }
        }"""
        val result = WeatherPhotoPlanner.plan(raw, Instant.parse("2026-12-06T10:00:00Z"))
        assertEquals(8, result.size)
        assertEquals(4, result.count { it.imageKeys.first().contains("_day_") })
        assertEquals(4, result.count { it.imageKeys.first().contains("_night_") })
        assertTrue(result.all { it.imageKeys.size == WeatherPhotoPlanner.IMAGES_PER_CONDITION })
    }
}
