package com.odinwinchester.windowshome

import android.content.SharedPreferences
import java.time.Instant
import java.time.ZoneId

/** Persistent, per-category rotation for the bundled WEATHER tile artwork. */
class WeatherPhotoRotation(private val prefs: SharedPreferences) {
    fun select(code: Int, now: Long): String {
        val category = WeatherPhotoRules.category(code)
        val local = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
        val period = WeatherPhotoRules.period(local.hour)
        val slot = "${local.toLocalDate()}:$period:$category"
        val savedSlot = prefs.getString("weather_photo_slot", null)
        val savedName = prefs.getString("weather_photo_name", null)
        if (savedSlot == slot && savedName != null) return savedName

        // Twelve images per weather family gives the tile a larger local catalog
        // without introducing downloads, API quotas, or runtime network traffic.
        val candidates = (1..12).map { "weather_${category}_${it.toString().padStart(2, '0')}" }
        val historyKey = "weather_photo_history_$category"
        val history = prefs.getString(historyKey, "").orEmpty().split(',').filter(String::isNotBlank)
        val selected = WeatherPhotoRules.candidateOrder(slot, candidates, history).first()

        val nextHistory = (listOf(selected) + history.filterNot { it == selected }).take(9)
        prefs.edit()
            .putString("weather_photo_slot", slot)
            .putString("weather_photo_name", selected)
            .putString(historyKey, nextHistory.joinToString(","))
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

    fun candidateOrder(slot: String, candidates: List<String>, recent: List<String>): List<String> {
        if (candidates.isEmpty()) return emptyList()
        val start = Math.floorMod(slot.hashCode(), candidates.size)
        val all = candidates.indices.map { candidates[(start + it) % candidates.size] }
        val available = all.filterNot { it in recent }
        return available.ifEmpty { all }
    }
}
