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

    @Test fun prefersDaylightPhotoForNightAndReusesSameWeatherFamily() {
        assertEquals(
            listOf("clear_day_1", "clear_sunset_1", "clear_morning_1"),
            WeatherPhotoRules.periodFallbackKeys("clear_night_1")
        )
        assertEquals(
            listOf("rain_day_2", "rain_sunset_2", "rain_night_2"),
            WeatherPhotoRules.periodFallbackKeys("rain_morning_2")
        )
        assertEquals(emptyList<String>(), WeatherPhotoRules.periodFallbackKeys("rain_1"))
    }

    @Test fun mapsNewWeatherPhotoKeysToLegacyLocalCacheKeys() {
        assertEquals("rain_1", WeatherPhotoRules.legacyKeyForLocalLookup("rain_night_1"))
        assertEquals("clear_2", WeatherPhotoRules.legacyKeyForLocalLookup("clear_morning_2"))
        assertEquals(null, WeatherPhotoRules.legacyKeyForLocalLookup("rain_1"))
        assertEquals(null, WeatherPhotoRules.legacyKeyForLocalLookup("rain_unknown_1"))
    }

    @Test fun acceptsOpenverseLicensesThatAllowModification() {
        assertEquals(true, WeatherPhotoRules.isOpenverseLicense("cc0"))
        assertEquals(true, WeatherPhotoRules.isOpenverseLicense("pdm"))
        assertEquals(false, WeatherPhotoRules.isOpenverseLicense("by"))
        assertEquals(false, WeatherPhotoRules.isOpenverseLicense("by-sa"))
        assertEquals(false, WeatherPhotoRules.isOpenverseLicense("by-nc"))
        assertEquals(false, WeatherPhotoRules.isOpenverseLicense("all-rights-reserved"))
    }

    @Test fun acceptsOnlyCc0AndPublicDomainLicenses() {
        assertEquals(true, WeatherPhotoRules.isReusableLicense("CC0 1.0"))
        assertEquals(true, WeatherPhotoRules.isReusableLicense("Public domain"))
        assertEquals(true, WeatherPhotoRules.isReusableLicense("PD"))
        assertEquals(false, WeatherPhotoRules.isReusableLicense("CC BY-SA 4.0"))
        assertEquals(false, WeatherPhotoRules.isReusableLicense("All rights reserved"))
        assertEquals(false, WeatherPhotoRules.isReusableLicense(""))
    }

    @Test fun keepsPhotosUsableBeyondRefreshIntervalAndRetriesAfterThirtyMinutes() {
        // Use a realistic positive epoch timestamp so dates several days earlier stay valid.
        val now = 1_000_000_000_000L
        assertEquals(true, WeatherPhotoRules.isRefreshFresh(now - 1, now))
        assertEquals(true, WeatherPhotoRules.isRefreshFresh(now - 6 * 24 * 60 * 60_000L, now))
        assertEquals(false, WeatherPhotoRules.isRefreshFresh(now - 7 * 24 * 60 * 60_000L, now))
        assertEquals(false, WeatherPhotoRules.isRefreshFresh(now + 1, now))
        assertEquals(true, WeatherPhotoRules.isRetryReady(now - 30 * 60_000L, now))
        assertEquals(false, WeatherPhotoRules.isRetryReady(now - 29 * 60_000L, now))
    }

    @Test fun libraryCleanupNeverEvictsTheLastPhotoInAWeatherFamily() {
        assertEquals(false, WeatherPhotoRules.canEvictFamilyCopy(0))
        assertEquals(false, WeatherPhotoRules.canEvictFamilyCopy(1))
        assertEquals(true, WeatherPhotoRules.canEvictFamilyCopy(2))
        assertEquals(true, WeatherPhotoRules.canEvictFamilyCopy(3))
    }

    @Test fun enforcesTwoMegabyteImageLimit() {
        assertEquals(true, WeatherPhotoRules.isImageWithinLimit(1L))
        assertEquals(true, WeatherPhotoRules.isImageWithinLimit(2L * 1024 * 1024))
        assertEquals(false, WeatherPhotoRules.isImageWithinLimit(0L))
        assertEquals(false, WeatherPhotoRules.isImageWithinLimit(2L * 1024 * 1024 + 1L))
    }

    @Test fun buildsExternalPhotoQueriesFromWeatherAndDayPeriod() {
        assertEquals("clear sunny sky morning photography", WeatherPhotoRules.searchQuery("clear_morning"))
        assertEquals("rainy landscape sunset photography", WeatherPhotoRules.searchQuery("rain_sunset"))
        assertEquals("thunderstorm sky night photography", WeatherPhotoRules.searchQuery("storm_night"))
    }
}
