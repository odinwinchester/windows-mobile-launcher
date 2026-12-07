package com.odinwinchester.windowshome

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Builds a compact image-preparation plan from the next 24 hours of hourly data.
 * Weather family and local day period are both part of the key, so rain at night
 * cannot accidentally reuse a daytime rain photograph.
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
        var currentFamilyPeriod: String? = null

        fun add(code: Int, hour: Int) {
            if (code < 0) return
            val key = "${WeatherPhotoRules.category(code)}_${WeatherPhotoRules.period(hour)}"
            counts[key] = (counts[key] ?: 0) + 1
        }

        response.optJSONObject("current")?.optInt("weather_code", -1)?.takeIf { it >= 0 }?.let {
            currentFamilyPeriod = "${WeatherPhotoRules.category(it)}_${WeatherPhotoRules.period(nowLocal.hour)}"
            add(it, nowLocal.hour)
        }

        val length = minOf(times.length(), codes.length())
        for (index in 0 until length) {
            val localTime = runCatching {
                LocalDateTime.parse(times.optString(index), formatter).atZone(zone)
            }.getOrNull() ?: continue
            if (localTime.isBefore(nowLocal) || !localTime.isBefore(end)) continue
            add(codes.optInt(index, -1), localTime.hour)
        }

        return counts.entries
            // The live condition is always prepared first; forecast frequency
            // must never crowd the image currently needed by the weather tile.
            .sortedWith(
                compareBy<Map.Entry<String, Int>> { if (it.key == currentFamilyPeriod) 0 else 1 }
                    .thenByDescending { it.value }
                    .thenBy { it.key }
            )
            .take(MAX_CONDITIONS)
            .map { (familyPeriod, occurrences) ->
                WeatherPhotoConditionPlan(
                    category = familyPeriod,
                    occurrences = occurrences,
                    imageKeys = (1..IMAGES_PER_CONDITION).map { slot -> "${familyPeriod}_${slot}" }
                )
            }
    }
}
