package com.odinwinchester.windowshome

import android.content.SharedPreferences
import java.time.Instant
import java.time.ZoneId

/** Persists a stable photo key for the current weather family and local day period. */
class WeatherPhotoRotation(private val prefs: SharedPreferences) {
    fun select(code: Int, now: Long, timezone: String? = null): String {
        val category = WeatherPhotoRules.category(code)
        val zone = timezone?.takeIf(String::isNotBlank)?.let { value ->
            runCatching { ZoneId.of(value) }.getOrNull()
        } ?: ZoneId.systemDefault()
        val local = Instant.ofEpochMilli(now).atZone(zone)
        val period = WeatherPhotoRules.period(local.hour)
        val imageSlot = if (local.hour < 12) 1 else 2
        val selected = "${category}_${period}_${imageSlot}"
        val slot = "${local.toLocalDate()}:${period}:${category}:${zone.id}"
        if (prefs.getString("weather_photo_slot", null) != slot ||
            prefs.getString("weather_photo_name", null) != selected
        ) {
            prefs.edit()
                .putString("weather_photo_slot", slot)
                .putString("weather_photo_name", selected)
                .apply()
        }
        return selected
    }
}

object WeatherPhotoRules {
    const val PHOTO_REFRESH_INTERVAL = 7 * 24 * 60 * 60_000L

    fun category(code: Int): String = when (code) {
        0 -> "clear"
        1, 2 -> "partly"
        3 -> "cloudy"
        45, 48 -> "fog"
        in 51..67, in 80..82 -> "rain"
        in 71..77, 85, 86 -> "snow"
        in 95..99 -> "storm"
        else -> "cloudy"
    }

    fun period(hour: Int): String = when (hour) {
        in 5..9 -> "morning"
        in 10..16 -> "day"
        in 17..19 -> "sunset"
        else -> "night"
    }

    /** Preferred same-family period keys when the exact photo is unavailable. */
    fun periodFallbackKeys(key: String): List<String> {
        val parts = key.split('_')
        if (parts.size != 3 || parts[1] !in setOf("morning", "day", "sunset", "night")) return emptyList()
        val preferred = if (parts[1] == "night") {
            listOf("day", "sunset", "morning")
        } else {
            listOf("day", "sunset", "morning", "night")
        }
        return preferred.distinct().filter { it != parts[1] }
            .map { period -> "${parts[0]}_${period}_${parts[2]}" }
    }

    /** Maps a new category_period_slot key to its pre-period category_slot cache key. */
    fun legacyKeyForLocalLookup(key: String): String? {
        val parts = key.split('_')
        if (parts.size != 3 || parts[1] !in setOf("morning", "day", "sunset", "night")) return null
        return "${parts[0]}_${parts[2]}"
    }

    fun isOpenverseLicense(value: String): Boolean =
        value.trim().lowercase() in setOf("cc0", "pdm")

    fun isReusableLicense(value: String): Boolean =
        value.contains("CC0", ignoreCase = true) ||
            value.contains("public domain", ignoreCase = true) ||
            value.trim().equals("PD", ignoreCase = true)

    fun isRefreshFresh(lastModified: Long, now: Long): Boolean =
        lastModified > 0L && now >= lastModified && now - lastModified < PHOTO_REFRESH_INTERVAL

    fun canEvictFamilyCopy(remainingImages: Int): Boolean = remainingImages > 1

    fun isRetryReady(lastAttempt: Long, now: Long): Boolean =
        now >= lastAttempt && now - lastAttempt >= 30 * 60_000L

    fun isImageWithinLimit(byteCount: Long): Boolean = byteCount in 1..(2L * 1024 * 1024)

    /** Keys support both legacy category_slot and new category_period_slot formats. */
    fun searchQuery(key: String): String {
        val parts = key.split('_')
        val category = parts.firstOrNull()
        val period = parts.getOrNull(1)?.takeIf { it in setOf("morning", "day", "sunset", "night") }
        val condition = when (category) {
            "clear" -> "clear sunny sky"
            "partly" -> "partly cloudy sky"
            "cloudy" -> "overcast cloudy sky"
            "fog" -> "foggy landscape"
            "rain" -> "rainy landscape"
            "snow" -> "snowy landscape"
            "storm" -> "thunderstorm sky"
            else -> "weather landscape"
        }
        val time = when (period) {
            "morning" -> "morning"
            "day" -> "daylight"
            "sunset" -> "sunset"
            "night" -> "night"
            else -> ""
        }
        return listOf(condition, time, "photography").filter(String::isNotBlank).joinToString(" ")
    }
}
