package com.odinwinchester.windowshome

import android.content.SharedPreferences
import java.time.Instant
import java.time.ZoneId

/** Persists a stable remote-photo key for the current weather category and local day period. */
class WeatherPhotoRotation(private val prefs: SharedPreferences) {
    fun select(code: Int, now: Long): String {
        val category = WeatherPhotoRules.category(code)
        val local = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
        val period = WeatherPhotoRules.period(local.hour)
        val slot = "${local.toLocalDate()}:$period:$category"
        val savedSlot = prefs.getString("weather_photo_slot", null)
        val savedName = prefs.getString("weather_photo_name", null)
        if (savedSlot == slot && savedName == "${category}_$period") return savedName

        // A stable category/period key lets the disk cache reuse one remote photo
        // for 24 hours without embedding a photo catalog in the APK.
        val selected = "${category}_$period"
        prefs.edit()
            .putString("weather_photo_slot", slot)
            .putString("weather_photo_name", selected)
            .apply()
        return selected
    }
}

object WeatherPhotoRules {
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

    fun candidateOrder(slot: String, candidates: List<String>, recent: List<String>): List<String> {
        if (candidates.isEmpty()) return emptyList()
        val start = Math.floorMod(slot.hashCode(), candidates.size)
        val all = candidates.indices.map { candidates[(start + it) % candidates.size] }
        val available = all.filterNot { it in recent }
        return available.ifEmpty { all }
    }
}
