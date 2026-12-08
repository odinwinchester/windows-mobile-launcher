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

    @Test fun weatherPhotoKeysIgnoreTheTimeOfDay() {
        assertEquals("clear", WeatherPhotoRules.categoryFromKey("clear_1"))
        assertEquals(2, WeatherPhotoRules.slotFromKey("rain_2"))
        assertEquals("rainy landscape photography", WeatherPhotoRules.searchQuery("rain_1"))
        assertEquals("clear sunny sky photography", WeatherPhotoRules.searchQuery("clear_night_1"))
    }

    @Test fun choosesVisuallyCompatibleFallbackFamilies() {
        assertEquals(listOf("partly", "cloudy"), WeatherPhotoRules.compatibleCategories("clear"))
        assertEquals(listOf("storm", "cloudy"), WeatherPhotoRules.compatibleCategories("rain"))
        assertEquals(listOf("rain", "cloudy"), WeatherPhotoRules.compatibleCategories("storm"))
        assertEquals("rain", WeatherPhotoRules.storedPhotoFamily("rain_night_2"))
        assertEquals("clear", WeatherPhotoRules.storedPhotoFamily("clear_day_1"))
        assertEquals("clear", WeatherPhotoRules.storedPhotoFamily("clear_1"))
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

    @Test fun buildsExternalPhotoQueriesFromWeatherFamilyOnly() {
        assertEquals("clear sunny sky photography", WeatherPhotoRules.searchQuery("clear_1"))
        assertEquals("rainy landscape photography", WeatherPhotoRules.searchQuery("rain_2"))
        assertEquals("thunderstorm sky photography", WeatherPhotoRules.searchQuery("storm_night_1"))
    }
}
