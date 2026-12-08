package com.odinwinchester.windowshome

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Builds separate daytime/nighttime photo pools from the next 24 hours. */
data class WeatherPhotoConditionPlan(
    val category: String,
    val occurrences: Int,
    val imageKeys: List<String>
)

object WeatherPhotoPlanner {
    const val HORIZON_HOURS = 24
    const val MAX_CONDITIONS_PER_PERIOD = 4
    const val IMAGES_PER_CONDITION = 2

    fun plan(raw: String, now: Instant): List<WeatherPhotoConditionPlan> {
        val response = JSONObject(raw)
        val hourly = response.optJSONObject("hourly") ?: return emptyList()
        val times = hourly.optJSONArray("time") ?: return emptyList()
        val codes = hourly.optJSONArray("weather_code") ?: return emptyList()
        val daylight = hourly.optJSONArray("is_day") ?: return emptyList()
        val zone = runCatching {
            ZoneId.of(response.optString("timezone").takeIf(String::isNotBlank) ?: "UTC")
        }.getOrDefault(ZoneId.of("UTC"))
        val formatter = DateTimeFormatter.ISO_LOCAL_DATE_TIME
        val nowLocal = now.atZone(zone)
        val end = nowLocal.plusHours(HORIZON_HOURS.toLong())
        val counts = linkedMapOf<String, Int>()
        var currentKey: String? = null
        val current = response.optJSONObject("current")
        current?.optInt("weather_code", -1)?.takeIf { it >= 0 }?.let { code ->
            val period = if (current.optInt("is_day", 1) == 1) "day" else "night"
            currentKey = "${WeatherPhotoRules.category(code)}_${period}"
            counts[currentKey!!] = (counts[currentKey!!] ?: 0) + 1
        }

        val length = minOf(times.length(), codes.length(), daylight.length())
        for (index in 0 until length) {
            val localTime = runCatching {
                LocalDateTime.parse(times.optString(index), formatter).atZone(zone)
            }.getOrNull() ?: continue
            if (localTime.isBefore(nowLocal) || !localTime.isBefore(end)) continue
            val code = codes.optInt(index, -1)
            if (code < 0) continue
            val period = if (daylight.optInt(index, 1) == 1) "day" else "night"
            val key = "${WeatherPhotoRules.category(code)}_${period}"
            counts[key] = (counts[key] ?: 0) + 1
        }

        return listOf("day", "night").flatMap { period ->
            counts.entries
                .filter { it.key.endsWith("_$period") }
                .sortedWith(
                    compareBy<Map.Entry<String, Int>> { if (it.key == currentKey) 0 else 1 }
                        .thenByDescending { it.value }
                        .thenBy { it.key }
                )
                .take(MAX_CONDITIONS_PER_PERIOD)
                .map { (key, occurrences) ->
                    WeatherPhotoConditionPlan(
                        category = key.substringBeforeLast('_'),
                        occurrences = occurrences,
                        imageKeys = (1..IMAGES_PER_CONDITION).map { slot -> "${key}_${slot}" }
                    )
                }
        }
    }
}
