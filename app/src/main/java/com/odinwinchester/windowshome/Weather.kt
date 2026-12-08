package com.odinwinchester.windowshome

import android.content.SharedPreferences
import java.net.URL
import java.util.Locale
import java.time.Instant
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject
import android.os.Handler
import android.os.Looper

data class WeatherPlace(val label: String, val latitude: Double, val longitude: Double) {
    init { require(latitude in -90.0..90.0 && longitude in -180.0..180.0) }
    fun key() = "$latitude,$longitude"
}

data class Forecast(
    val temperature: Int,
    val code: Int,
    val low: Int,
    val high: Int,
    val fetched: Long,
    val photoPlan: List<WeatherPhotoConditionPlan> = emptyList(),
    val timezone: String = "UTC",
    val isDay: Boolean = true
)

data class ForecastCycle(val value: Forecast? = null, val failed: Boolean = false, val next: Long = 0L) {
    fun finish(result: Forecast?, now: Long) =
        ForecastCycle(result ?: value, result == null, WeatherRules.next(now, result != null))
}

object WeatherRules {
    const val period = 30 * 60_000L
    const val retry = 5 * 60_000L
    fun isStale(value: Forecast, now: Long) = now - value.fetched >= period
    fun next(now: Long, success: Boolean) = now + if (success) period else retry
    fun parse(raw: String, now: Long): Forecast {
        val response = JSONObject(raw)
        val current = response.getJSONObject("current")
        val daily = response.getJSONObject("daily")
        fun degrees(number: Double): Int {
            require(number in -120.0..80.0)
            return Math.round(number).toInt()
        }
        return Forecast(degrees(current.getDouble("temperature_2m")), current.getInt("weather_code"),
            degrees(daily.getJSONArray("temperature_2m_min").getDouble(0)),
            degrees(daily.getJSONArray("temperature_2m_max").getDouble(0)), now,
            WeatherPhotoPlanner.plan(raw, Instant.ofEpochMilli(now)),
            response.optString("timezone").takeIf(String::isNotBlank) ?: "UTC",
            current.optInt("is_day", 1) == 1)
    }

    fun description(code: Int): String = when (code) {
        0 -> "Céu limpo"
        1, 2, 3 -> "Nublado"
        45, 48 -> "Neblina"
        in 51..67, in 80..82 -> "Chuva"
        in 71..77, 85, 86 -> "Neve"
        in 95..99 -> "Trovoadas"
        else -> "Condição indisponível"
    }
}

class Weather(private val prefs: SharedPreferences, private val changed: () -> Unit) {
    private val photoRotation = WeatherPhotoRotation(prefs)
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var requestedKey: String? = null
    private var cachedKey: String? = null
    private var generation = 0
    private var closed = false
    var place: WeatherPlace? = readPlace()
        private set
    private var cycle = ForecastCycle()
    val value get() = cycle.value
    val failed get() = cycle.failed
    val photoPlan get() = cycle.value?.photoPlan.orEmpty()
    fun photoName(now: Long = System.currentTimeMillis()): String? =
        value?.let { photoRotation.select(it.code, now, it.timezone, it.isDay) }

    init { restore() }

    private fun readPlace(): WeatherPlace? = runCatching {
        WeatherPlace(prefs.getString("weather_label", null) ?: return null,
            prefs.getString("weather_lat", null)!!.toDouble(), prefs.getString("weather_lon", null)!!.toDouble())
    }.getOrNull()

    private fun restore() {
        val key = place?.key() ?: return
        if (key != prefs.getString("weather_key", null)) return
        val saved = Forecast(
            prefs.getInt("weather_temp", 0), prefs.getInt("weather_code", 0),
            prefs.getInt("weather_lo", 0), prefs.getInt("weather_hi", 0),
            prefs.getLong("weather_time", 0L),
            timezone = prefs.getString("weather_timezone", "UTC") ?: "UTC",
            isDay = prefs.getBoolean("weather_is_day", true)
        )
        cachedKey = key
        cycle = ForecastCycle(saved, next = if (saved.photoPlan.isEmpty()) 0L else saved.fetched + WeatherRules.period)
    }

    fun select(new: WeatherPlace) {
        place = new
        prefs.edit().putString("weather_label", new.label).putString("weather_lat", new.latitude.toString())
            .putString("weather_lon", new.longitude.toString()).apply()
        cycle = ForecastCycle(cycle.value.takeIf { cachedKey == new.key() })
        changed()
        refresh()
    }

    fun refresh(now: Long = System.currentTimeMillis()) {
        val selected = place ?: return
        val key = selected.key()
        if (closed || requestedKey == key || now < cycle.next) return
        requestedKey = key
        val version = ++generation
        executor.execute {
            val result = runCatching { fetch(selected) }.getOrNull()
            main.post {
                if (closed || generation != version) return@post
                requestedKey = null
                if (place?.key() != key) return@post
                cycle = cycle.finish(result, System.currentTimeMillis())
                if (result != null) {
                    cachedKey = key
                    prefs.edit().putString("weather_key", key).putInt("weather_temp", result.temperature)
                        .putInt("weather_code", result.code).putInt("weather_lo", result.low)
                        .putInt("weather_hi", result.high).putLong("weather_time", result.fetched)
                        .putString("weather_timezone", result.timezone)
                        .putBoolean("weather_is_day", result.isDay).apply()
                }
                changed()
            }
        }
    }

    private fun fetch(selected: WeatherPlace): Forecast {
        val coordinates = String.format(Locale.ROOT, "latitude=%.4f&longitude=%.4f", selected.latitude, selected.longitude)
        val uri = "https://api.open-meteo.com/v1/forecast?$coordinates&current=temperature_2m,weather_code,is_day" +
            "&daily=temperature_2m_max,temperature_2m_min&hourly=weather_code,is_day&forecast_hours=25&forecast_days=2&timezone=auto"
        val connection = URL(uri).openConnection() as HttpsURLConnection
        return try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.instanceFollowRedirects = false
            check(connection.responseCode == 200)
            WeatherRules.parse(connection.inputStream.bufferedReader().use { it.readText() }, System.currentTimeMillis())
        } finally {
            connection.disconnect()
        }
    }

    fun close() {
        closed = true
        executor.shutdownNow()
    }
}
