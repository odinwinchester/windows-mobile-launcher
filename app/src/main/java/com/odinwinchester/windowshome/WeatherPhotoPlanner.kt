package com.odinwinchester.windowshome

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Builds a compact image-preparation plan from the next 24 hours of Open-Meteo hourly data.
 * It selects weather families by forecast frequency, not one download per forecast hour.
 */
data class WeatherPhotoConditionPlan(
    val category: String,
    val occurrences: Int,
    val imageKeys: List<String>
)

object WeatherPhotoPlanner {
    const val HORIZON_HOURS = 24
    const val MAX_CONDITIONS = 4
    const val IMAGES_PER_CONDITION = 2

    fun plan(raw: String, now: Instant): List<WeatherPhotoConditionPlan> {
        val response = JSONObject(raw)
        val hourly = response.optJSONObject("hourly") ?: return emptyList()
        val times = hourly.optJSONArray("time") ?: return emptyList()
        val codes = hourly.optJSONArray("weather_code") ?: return emptyList()
        val zone = runCatching {
            ZoneId.of(response.optString("timezone").takeIf(String::isNotBlank) ?: "UTC")
        }.getOrDefault(ZoneId.of("UTC"))
        val formatter = DateTimeFormatter.ISO_LOCAL_DATE_TIME
        val nowLocal = now.atZone(zone)
        val end = nowLocal.plusHours(HORIZON_HOURS.toLong())
        val counts = linkedMapOf<String, Int>()
        response.optJSONObject("current")?.optInt("weather_code", -1)?.takeIf { it >= 0 }?.let { code ->
            val category = WeatherPhotoRules.category(code)
            counts[category] = 1
        }

        val length = minOf(times.length(), codes.length())
        for (index in 0 until length) {
            val localTime = runCatching {
                LocalDateTime.parse(times.optString(index), formatter).atZone(zone)
            }.getOrNull() ?: continue
            if (localTime.isBefore(nowLocal) || !localTime.isBefore(end)) continue
            val code = codes.optInt(index, -1)
            if (code < 0) continue
            val category = WeatherPhotoRules.category(code)
            counts[category] = (counts[category] ?: 0) + 1
        }

        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(MAX_CONDITIONS)
            .map { (category, occurrences) ->
                WeatherPhotoConditionPlan(
                    category = category,
                    occurrences = occurrences,
                    imageKeys = (1..IMAGES_PER_CONDITION).map { slot -> "${category}_${slot}" }
                )
            }
    }
}
