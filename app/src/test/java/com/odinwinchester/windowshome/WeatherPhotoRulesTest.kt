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

    @Test fun separatesPeriodKeysAndSearchQueries() {
        assertEquals("clear", WeatherPhotoRules.categoryFromKey("clear_day_1"))
        assertEquals("night", WeatherPhotoRules.periodFromKey("rain_night_2"))
        assertEquals(2, WeatherPhotoRules.slotFromKey("rain_night_2"))
        assertEquals("rainy landscape nighttime night sky stars moon photography",
            WeatherPhotoRules.searchQuery("rain_night_1"))
        assertEquals("clear sunny sky daytime daylight photography",
            WeatherPhotoRules.searchQuery("clear_day_1"))
    }

    @Test fun compatibleFallbacksStayWithinTheSamePeriod() {
        assertEquals(listOf("partly", "cloudy"), WeatherPhotoRules.compatibleCategories("clear"))
        assertEquals(listOf("storm", "cloudy"), WeatherPhotoRules.compatibleCategories("rain"))
        assertEquals("clear_day", WeatherPhotoRules.storedPhotoGroup("clear_day_1"))
        assertEquals("rain_night", WeatherPhotoRules.storedPhotoGroup("rain_night_2"))
        assertEquals("rain_morning_1", WeatherPhotoRules.legacyKeyForLocalLookup("rain_morning_1"))
    }

    @Test fun acceptsOnlyCc0AndPublicDomainLicenses() {
        assertEquals(true, WeatherPhotoRules.isOpenverseLicense("cc0"))
        assertEquals(true, WeatherPhotoRules.isOpenverseLicense("pdm"))
        assertEquals(false, WeatherPhotoRules.isOpenverseLicense("by-sa"))
        assertEquals(true, WeatherPhotoRules.isReusableLicense("CC0 1.0"))
        assertEquals(true, WeatherPhotoRules.isReusableLicense("Public domain"))
        assertEquals(false, WeatherPhotoRules.isReusableLicense("CC BY-SA 4.0"))
    }

    @Test fun deletedHashesExpireAfterFortyEightHours() {
        val now = 1_000_000_000_000L
        assertEquals(true, WeatherPhotoRules.isDeletedHashBlocked(now, now))
        assertEquals(true, WeatherPhotoRules.isDeletedHashBlocked(now, now + 47 * 60 * 60_000L))
        assertEquals(false, WeatherPhotoRules.isDeletedHashBlocked(now, now + 48 * 60 * 60_000L))
    }

    @Test fun enforcesImageSizeAndRetryLimits() {
        assertEquals(true, WeatherPhotoRules.isImageWithinLimit(1L))
        assertEquals(true, WeatherPhotoRules.isImageWithinLimit(2L * 1024 * 1024))
        assertEquals(false, WeatherPhotoRules.isImageWithinLimit(2L * 1024 * 1024 + 1L))
        val now = 1_000_000_000_000L
        assertEquals(true, WeatherPhotoRules.isRetryReady(now - 30 * 60_000L, now))
        assertEquals(false, WeatherPhotoRules.isRetryReady(now - 29 * 60_000L, now))
    }
}
