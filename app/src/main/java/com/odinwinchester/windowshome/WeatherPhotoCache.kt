package com.odinwinchester.windowshome

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import java.io.File
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

/**
 * Small, on-demand photo cache for the WEATHER tile.
 *
 * Commons is queried only when the category/period cache is absent or older than
 * 24 hours. Only CC0 and public-domain files are accepted, so the tile does not
 * silently reuse attribution-requiring images.
 */
internal class WeatherPhotoCache(context: Context) {
    private val directory = File(context.cacheDir, "weather_photos").apply { mkdirs() }

    fun cached(key: String, pixels: Int): Bitmap? {
        val file = imageFile(key)
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                val edge = pixels.coerceIn(80, 1200)
                val sample = (maxOf(info.size.width, info.size.height) / edge).coerceAtLeast(1)
                decoder.setTargetSampleSize(sample)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }.getOrNull()
    }

    fun needsRefresh(key: String, now: Long = System.currentTimeMillis()): Boolean {
        val file = imageFile(key)
        if (file.isFile && now - file.lastModified() < CACHE_TTL) return false
        val lastSearch = File(directory, ".last-search")
        if (lastSearch.exists() && now - lastSearch.lastModified() < GLOBAL_SEARCH_INTERVAL) return false
        val attempt = attemptFile(key)
        return !attempt.exists() || now - attempt.lastModified() >= RETRY_DELAY
    }

    fun refresh(key: String, now: Long = System.currentTimeMillis()): Boolean {
        File(directory, ".last-search").apply { parentFile?.mkdirs(); writeText(now.toString()) }
        attemptFile(key).apply { parentFile?.mkdirs(); writeText(now.toString()) }
        val downloaded = runCatching { findAndDownload(key) }.getOrNull() ?: return false
        val target = imageFile(key)
        val temporary = File(directory, "${safeKey(key)}.tmp")
        return runCatching {
            temporary.writeBytes(downloaded)
            check(temporary.length() in 1..MAX_IMAGE_BYTES)
            if (target.exists()) target.delete()
            check(temporary.renameTo(target))
            target.setLastModified(now)
            attemptFile(key).delete()
            trimCache()
            true
        }.getOrDefault(false)
    }

    private fun findAndDownload(key: String): ByteArray? {
        val query = WeatherPhotoRules.searchQuery(key)
        val endpoint = "https://commons.wikimedia.org/w/api.php?action=query&generator=search" +
            "&gsrsearch=${encode(query)}&gsrnamespace=6&gsrlimit=12" +
            "&prop=imageinfo&iiprop=url%7Cmime%7Csize%7Cextmetadata&iiurlwidth=1280&format=json"
        val response = request(endpoint, API_RESPONSE_LIMIT) ?: return null
        val pages = JSONObject(String(response, Charsets.UTF_8)).optJSONObject("query")?.optJSONObject("pages") ?: return null
        val iterator = pages.keys()
        while (iterator.hasNext()) {
            val page = pages.optJSONObject(iterator.next()) ?: continue
            val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
            val mime = info.optString("thumbmime", info.optString("mime"))
            if (!mime.startsWith("image/")) continue
            val metadata = info.optJSONObject("extmetadata")
            val license = metadata?.optJSONObject("LicenseShortName")?.optString("value").orEmpty()
            if (!isReusableLicense(license)) continue
            val imageUrl = info.optString("thumburl").ifBlank { info.optString("url") }
            if (!imageUrl.startsWith("https://upload.wikimedia.org/")) continue
            val bytes = request(imageUrl, MAX_IMAGE_BYTES) ?: continue
            if (bytes.isNotEmpty()) return bytes
        }
        return null
    }

    private fun request(address: String, limit: Int): ByteArray? {
        val connection = (URL(address).openConnection() as HttpsURLConnection)
        return try {
            connection.connectTimeout = CONNECT_TIMEOUT
            connection.readTimeout = READ_TIMEOUT
            connection.instanceFollowRedirects = true
            connection.setRequestProperty(
                "User-Agent",
                "LimiarAndroidLauncher/4.0 (weather photo tile; https://github.com/odinwinchester/windows-mobile-launcher)"
            )
            if (connection.responseCode != HttpsURLConnection.HTTP_OK) return null
            val type = connection.contentType.orEmpty().substringBefore(';').trim()
            if (address.contains("upload.wikimedia.org") && !type.startsWith("image/")) return null
            val declared = connection.contentLengthLong
            if (declared > limit) return null
            connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > limit) return null
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun trimCache() {
        val files = directory.listFiles()?.filter { it.isFile && it.extension == "img" }.orEmpty()
        var total = files.sumOf(File::length)
        if (total <= MAX_CACHE_BYTES) return
        for (file in files.sortedBy(File::lastModified)) {
            if (total <= MAX_CACHE_BYTES) break
            total -= file.length()
            file.delete()
        }
    }

    private fun imageFile(key: String) = File(directory, "${safeKey(key)}.img")
    private fun attemptFile(key: String) = File(directory, "${safeKey(key)}.attempt")
    private fun safeKey(key: String) = key.lowercase().replace(Regex("[^a-z0-9_-]"), "_")
    private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun isReusableLicense(value: String): Boolean =
        value.contains("CC0", ignoreCase = true) ||
            value.contains("public domain", ignoreCase = true) ||
            value.trim().equals("PD", ignoreCase = true)

    companion object {
        const val CACHE_TTL = 24 * 60 * 60_000L
        const val RETRY_DELAY = 30 * 60_000L
        private const val GLOBAL_SEARCH_INTERVAL = 5 * 60_000L
        private const val CONNECT_TIMEOUT = 7_000
        private const val READ_TIMEOUT = 10_000
        private const val API_RESPONSE_LIMIT = 2 * 1024 * 1024
        private const val MAX_IMAGE_BYTES = 3 * 1024 * 1024
        private const val MAX_CACHE_BYTES = 8L * 1024 * 1024
    }
}
