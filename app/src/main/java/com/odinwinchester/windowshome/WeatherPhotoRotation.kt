package com.odinwinchester.windowshome

import android.content.SharedPreferences
import java.time.Instant
import java.time.ZoneId

/** Persists a stable remote-photo key for the current weather category and local day period. */
class WeatherPhotoRotation(private val prefs: SharedPreferences) {
    fun select(code: Int, now: Long): String {
        val category = WeatherPhotoRules.category(code)
        val local = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
        val period = if (local.hour < 12) "first_half" else "second_half"
        val slot = "${local.toLocalDate()}:$period:$category"
        val savedSlot = prefs.getString("weather_photo_slot", null)
        val savedName = prefs.getString("weather_photo_name", null)
        val imageSlot = if (local.hour < 12) 1 else 2
        if (savedSlot == slot && savedName == "${category}_$imageSlot") return "${category}_$imageSlot"

        // Use one of the two images preloaded for this weather family.
        val selected = "${category}_$imageSlot"
        prefs.edit()
            .putString("weather_photo_slot", slot)
            .putString("weather_photo_name", selected)
            .apply()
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

    fun isOpenverseLicense(value: String): Boolean =
        value.trim().lowercase() in setOf("cc0", "pdm")

    fun isReusableLicense(value: String): Boolean =
        value.contains("CC0", ignoreCase = true) ||
            value.contains("public domain", ignoreCase = true) ||
            value.trim().equals("PD", ignoreCase = true)

    /** A photo stays usable forever; this interval only decides when to look for a better copy. */
    fun isRefreshFresh(lastModified: Long, now: Long): Boolean =
        lastModified > 0L && now >= lastModified && now - lastModified < PHOTO_REFRESH_INTERVAL

    fun canEvictFamilyCopy(remainingImages: Int): Boolean = remainingImages > 1

    fun isRetryReady(lastAttempt: Long, now: Long): Boolean =
        now >= lastAttempt && now - lastAttempt >= 30 * 60_000L

    fun isImageWithinLimit(byteCount: Long): Boolean = byteCount in 1..(2L * 1024 * 1024)

    fun searchQuery(key: String): String {
        val parts = key.split('_', limit = 2)
        val condition = when (parts.firstOrNull()) {
            "clear" -> "sunny sky"
            "partly" -> "partly cloudy sky"
            "cloudy" -> "overcast cloudy sky"
            "fog" -> "foggy landscape"
            "rain" -> "rainy landscape"
            "snow" -> "snowy landscape"
            "storm" -> "thunderstorm sky"
            else -> "weather landscape"
        }
        val period = when (parts.getOrNull(1)) {
            "morning" -> "morning"
            "day" -> "daylight"
            "sunset" -> "sunset"
            "night" -> "night"
            else -> ""
        }
        return listOf(condition, period, "photography").filter(String::isNotBlank).joinToString(" ")
    }

}
