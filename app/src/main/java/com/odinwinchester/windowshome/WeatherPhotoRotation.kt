package com.odinwinchester.windowshome

import android.content.SharedPreferences

/** Selects an image from the correct daytime or nighttime pool. */
class WeatherPhotoRotation(private val prefs: SharedPreferences) {
    fun select(code: Int, now: Long, timezone: String? = null, isDay: Boolean = true): String {
        val category = WeatherPhotoRules.category(code)
        val period = if (isDay) "day" else "night"
        val zone = timezone?.takeIf(String::isNotBlank)?.let { value ->
            runCatching { java.time.ZoneId.of(value) }.getOrNull()
        } ?: java.time.ZoneId.systemDefault()
        val local = java.time.Instant.ofEpochMilli(now).atZone(zone)
        val imageSlot = if (local.toLocalDate().dayOfYear % 2 == 0) 1 else 2
        val selected = "${category}_${period}_${imageSlot}"
        val slot = "${local.toLocalDate()}:$period:$category:${zone.id}:$imageSlot"
        if (prefs.getString("weather_photo_slot", null) != slot ||
            prefs.getString("weather_photo_name", null) != selected
        ) {
            prefs.edit().putString("weather_photo_slot", slot)
                .putString("weather_photo_name", selected).apply()
        }
        return selected
    }
}

object WeatherPhotoRules {
    const val PHOTO_REFRESH_INTERVAL = 7 * 24 * 60 * 60_000L
    const val DELETED_HASH_RETENTION = 48 * 60 * 60_000L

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

    fun categoryFromKey(key: String): String = key.substringBefore('_').lowercase()
    fun periodFromKey(key: String): String =
        key.split('_').getOrNull(1)?.takeIf { it == "day" || it == "night" } ?: "day"
    fun slotFromKey(key: String): Int =
        key.substringAfterLast('_').toIntOrNull()?.takeIf { it in 1..2 } ?: 1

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

    fun storedPhotoFamily(name: String): String = name.substringBefore('_').lowercase()
    fun storedPhotoGroup(name: String): String {
        val parts = name.lowercase().split('_')
        val period = parts.firstOrNull { it == "day" || it == "night" } ?: "day"
        return "${storedPhotoFamily(name)}_$period"
    }

    fun legacyKeyForLocalLookup(key: String): String? {
        val parts = key.split('_')
        if (parts.size != 3 || parts[1] !in setOf("morning", "day", "sunset", "night")) return null
        return "${parts[0]}_${parts[1]}_${parts[2]}"
    }

    fun isOpenverseLicense(value: String): Boolean = value.trim().lowercase() in setOf("cc0", "pdm")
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
    fun isDeletedHashBlocked(deletedAt: Long, now: Long): Boolean =
        now >= deletedAt && now - deletedAt < DELETED_HASH_RETENTION

    fun searchQuery(key: String): String {
        val condition = when (categoryFromKey(key)) {
            "clear" -> "clear sunny sky"
            "partly" -> "partly cloudy sky"
            "cloudy" -> "overcast cloudy sky"
            "fog" -> "foggy landscape"
            "rain" -> "rainy landscape"
            "snow" -> "snowy landscape"
            "storm" -> "thunderstorm sky"
            else -> "weather landscape"
        }
        val time = if (periodFromKey(key) == "night") "nighttime night sky stars moon" else "daytime daylight"
        return "$condition $time photography"
    }
}
