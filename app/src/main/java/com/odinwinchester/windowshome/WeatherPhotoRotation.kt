package com.odinwinchester.windowshome

import android.content.SharedPreferences
import java.time.Instant
import java.time.ZoneId

/** Persists a photo key by weather family; day period never changes the family. */
class WeatherPhotoRotation(private val prefs: SharedPreferences) {
    fun select(code: Int, now: Long, timezone: String? = null): String {
        val category = WeatherPhotoRules.category(code)
        val zone = timezone?.takeIf(String::isNotBlank)?.let { value ->
            runCatching { ZoneId.of(value) }.getOrNull()
        } ?: ZoneId.systemDefault()
        val local = Instant.ofEpochMilli(now).atZone(zone)
        // Two existing photos may alternate during the day, but both belong to
        // the same condition family and are reused at every time of day.
        val imageSlot = if (local.hour < 12) 1 else 2
        val selected = "${category}_${imageSlot}"
        val slot = "${local.toLocalDate()}:${category}:${zone.id}:${imageSlot}"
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

    fun categoryFromKey(key: String): String = key.substringBefore('_').lowercase()

    fun slotFromKey(key: String): Int =
        key.substringAfterLast('_').toIntOrNull()?.takeIf { it in 1..2 } ?: 1

    /** Compatible visual families used only when the requested family has no local photo. */
    fun compatibleCategories(category: String): List<String> = when (category.lowercase()) {
        "clear" -> listOf("partly", "cloudy")
        "partly" -> listOf("clear", "cloudy")
        "cloudy" -> listOf("partly", "fog", "clear")
        "fog" -> listOf("cloudy", "partly")
        "rain" -> listOf("storm", "cloudy")
        "storm" -> listOf("rain", "cloudy")
        "snow" -> listOf("cloudy", "fog")
        else -> listOf("cloudy", "partly")
    }

    /** Identifies the weather family in both new and legacy bundled filenames. */
    fun storedPhotoFamily(name: String): String {
        val parts = name.lowercase().split('_')
        return if (parts.size >= 3 && parts[1] in setOf("morning", "day", "sunset", "night")) {
            parts[0]
        } else {
            parts.firstOrNull().orEmpty()
        }
    }

    /** Retained for compatibility with older period-based cache keys. */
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

    /** Search terms describe the weather family only, never a time of day. */
    fun searchQuery(key: String): String {
        val category = categoryFromKey(key)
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
        return "$condition photography"
    }
}
