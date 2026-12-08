package com.odinwinchester.windowshome

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.text.Html
import android.system.Os
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

/** Persistent, quota-bounded local photo library for the WEATHER tile. */
internal class WeatherPhotoCache(context: Context) {
    // filesDir survives cache eviction and ordinary offline periods; weather photos are a small local library.
    // One app-private library shared by all Limiar features; weather is its first collection.
    private val appContext = context.applicationContext
    private val directory = File(appContext.filesDir, "Limiar/Biblioteca/Clima").apply { mkdirs() }
    private val deletedHashesFile = File(directory, "deleted-image-hashes.json")
    @Volatile private var prepared = false

    /**
     * Migrate/copy the starter pack off the main thread. Multiple workers may
     * request it, but the operation runs once and is safe against races.
     */
    @Synchronized
    fun prepare() {
        if (prepared) return
        purgeDeletedHashes(System.currentTimeMillis())
        // Migrate both historical cache locations without deleting the originals.
        listOf(File(appContext.filesDir, "weather_photos"), File(appContext.cacheDir, "weather_photos"))
            .forEach { legacy ->
                legacy.listFiles()?.filter { it.isFile }?.forEach { old ->
                    val key = old.nameWithoutExtension
                    val family = key.substringBeforeLast('_', "outros")
                    val targetDir = File(directory, family).apply { mkdirs() }
                    val target = File(targetDir, old.name)
                    if (!target.exists()) runCatching { old.copyTo(target, overwrite = false) }
                }
            }
        copyBundledPhotoPack()
        // Apply the same two-per-condition/per-period cap to the bundled and
        // migrated library before the first weather forecast uses it.
        trimCache()
        prepared = true
    }

    /** Copies the APK starter pack once; existing user-downloaded photos are never overwritten. */
    private fun copyBundledPhotoPack() {
        fun copyAsset(path: String, target: File) {
            val children = appContext.assets.list(path).orEmpty()
            if (children.isEmpty()) {
                if (target.exists() || !(path.endsWith(".img") || path.endsWith(".json"))) return
                runCatching {
                    target.parentFile?.mkdirs()
                    val temporary = File(target.parentFile, target.name + ".tmp")
                    appContext.assets.open(path).use { input ->
                        temporary.outputStream().use { output -> input.copyTo(output) }
                    }
                    if (!target.exists()) temporary.renameTo(target) else temporary.delete()
                }
                return
            }
            target.mkdirs()
            children.forEach { child -> copyAsset("$path/$child", File(target, child)) }
        }
        copyAsset("weather_photos", directory)
    }

    fun cached(key: String, pixels: Int): Bitmap? {
        val file = existingImageFile(key)
        if (!file.isFile || file.length() <= 0L) return null
        val decoded = runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                val edge = pixels.coerceIn(80, 1200)
                val sample = (maxOf(info.size.width, info.size.height) / edge).coerceAtLeast(1)
                decoder.setTargetSampleSize(sample)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }.getOrNull()
        if (decoded == null) {
            // A corrupt entry is removed so it can be replaced on the next allowed attempt.
            file.delete()
            existingMetadataFile(key).delete()
        }
        return decoded
    }

    /** Attribution/source details are retained beside the cached image for later display. */
    fun sourceMetadata(key: String): JSONObject? = runCatching {
        val file = existingMetadataFile(key)
        if (file.isFile && file.length() <= MAX_METADATA_BYTES) JSONObject(file.readText()) else null
    }.getOrNull()

    fun needsRefresh(key: String, now: Long = System.currentTimeMillis()): Boolean {
        // A compatible fallback keeps the tile populated, but it must not stop
        // the exact condition/period image from being downloaded later.
        val exact = imageFile(key)
        if (exact.isFile && WeatherPhotoRules.isRefreshFresh(exact.lastModified(), now)) return false
        val attempt = existingAttemptFile(key)
        return !attempt.exists() || WeatherPhotoRules.isRetryReady(attempt.lastModified(), now)
    }

    fun refresh(key: String, now: Long = System.currentTimeMillis()): Boolean {
        attemptFile(key).apply { parentFile?.mkdirs(); writeText(now.toString()) }
        val downloaded = runCatching { findAndDownload(key) }.getOrNull() ?: return false
        val target = imageFile(key)
        val folder = categoryDirectory(key).apply { mkdirs() }
        val temporary = File(folder, "${safeKey(key)}.tmp")
        val metadataTemp = File(folder, "${safeKey(key)}.json.tmp")
        return runCatching {
            check(WeatherPhotoRules.isImageWithinLimit(downloaded.bytes.size.toLong()))
            check(isDecodableImage(downloaded.bytes))
            temporary.writeBytes(downloaded.bytes)
            check(temporary.length() in 1..MAX_IMAGE_BYTES)
            check(!isHashBlocked(downloaded.bytes, now))
            val replacedBytes = target.takeIf(File::isFile)?.readBytes()
            metadataTemp.writeText(downloaded.metadata.toString())
            check(metadataTemp.length() <= MAX_METADATA_BYTES)
            // POSIX rename replaces an existing destination atomically. Never
            // delete the visible file first: readers must always see old or new.
            Os.rename(temporary.absolutePath, target.absolutePath)
            replacedBytes?.let { recordDeletedHash(it, now) }
            val metadataTarget = metadataFile(key)
            Os.rename(metadataTemp.absolutePath, metadataTarget.absolutePath)
            target.setLastModified(now)
            attemptFile(key).delete()
            trimCache()
            true
        }.getOrDefault(false).also {
            if (!it) {
                temporary.delete()
                metadataTemp.delete()
            }
        }
    }

    private data class DownloadedPhoto(val bytes: ByteArray, val metadata: JSONObject)

    private fun findAndDownload(key: String): DownloadedPhoto? =
        findAndDownloadOpenverse(key) ?: findAndDownloadCommons(key)

    private fun findAndDownloadOpenverse(key: String): DownloadedPhoto? {
        val query = WeatherPhotoRules.searchQuery(key)
        val endpoint = "https://api.openverse.org/v1/images/?q=${encode(query)}" +
            "&license=cc0,pdm&license_type=modification&category=photograph&size=medium&page_size=20"
        val response = request(endpoint, API_RESPONSE_LIMIT, imageOnly = false) ?: return null
        val results = JSONObject(String(response, Charsets.UTF_8)).optJSONArray("results") ?: return null
        val eligible = (0 until results.length()).mapNotNull { index ->
            val item = results.optJSONObject(index) ?: return@mapNotNull null
            val license = item.optString("license").lowercase()
            if (!WeatherPhotoRules.isOpenverseLicense(license) || item.optBoolean("mature", false)) return@mapNotNull null
            item
        }
        var checked = 0
        for (item in eligible) {
            val thumbnail = item.optString("thumbnail")
            if (thumbnail.isBlank()) continue
            if (checked++ >= MAX_CANDIDATES) break
            val bytes = request(thumbnail, MAX_IMAGE_BYTES, imageOnly = true) ?: continue
            if (!isDecodableImage(bytes) || isHashBlocked(bytes) || isAlreadyInLibrary(bytes)) continue
            val metadata = JSONObject()
                .put("provider", "Openverse")
                .put("title", item.optString("title"))
                .put("sourceUrl", item.optString("foreign_landing_url"))
                .put("license", item.optString("license") + " " + item.optString("license_version"))
                .put("licenseUrl", item.optString("license_url"))
                .put("artist", item.optString("creator"))
                .put("artistUrl", item.optString("creator_url"))
                .put("credit", item.optString("attribution"))
            return DownloadedPhoto(bytes, metadata)
        }
        return null
    }

    private fun findAndDownloadCommons(key: String): DownloadedPhoto? {
        val query = WeatherPhotoRules.searchQuery(key)
        val endpoint = "https://commons.wikimedia.org/w/api.php?action=query&generator=search" +
            "&gsrsearch=${encode(query)}&gsrnamespace=6&gsrlimit=8" +
            "&prop=imageinfo&iiprop=url%7Cmime%7Csize%7Cextmetadata&iiurlwidth=1280&format=json"
        val response = request(endpoint, API_RESPONSE_LIMIT, imageOnly = false) ?: return null
        val pages = JSONObject(String(response, Charsets.UTF_8))
            .optJSONObject("query")?.optJSONObject("pages") ?: return null
        val iterator = pages.keys()
        var checked = 0
        while (iterator.hasNext() && checked < MAX_CANDIDATES) {
            val page = pages.optJSONObject(iterator.next()) ?: continue
            val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
            val mime = info.optString("thumbmime", info.optString("mime"))
            if (!mime.startsWith("image/")) continue
            val ext = info.optJSONObject("extmetadata") ?: continue
            val license = plainText(ext.optJSONObject("LicenseShortName")?.optString("value").orEmpty())
            if (!isReusableLicense(license)) continue
            val imageUrl = info.optString("thumburl").ifBlank { info.optString("url") }
            if (imageUrl.isBlank()) continue
            checked++
            val bytes = request(imageUrl, MAX_IMAGE_BYTES, imageOnly = true) ?: continue
            if (!isDecodableImage(bytes) || isHashBlocked(bytes) || isAlreadyInLibrary(bytes)) continue

            val title = page.optString("title").removePrefix("File:")
            val descriptionUrl = info.optString("descriptionurl").ifBlank {
                "https://commons.wikimedia.org/wiki/" + encode(page.optString("title"))
            }
            val metadata = JSONObject()
                .put("title", title)
                .put("sourceUrl", descriptionUrl)
                .put("license", license)
                .put("artist", plainText(ext.optJSONObject("Artist")?.optString("value").orEmpty()))
                .put("credit", plainText(ext.optJSONObject("Credit")?.optString("value").orEmpty()))
            return DownloadedPhoto(bytes, metadata)
        }
        return null
    }

    /** Manually follows only HTTPS redirects that remain on the expected Wikimedia hosts. */
    private fun request(address: String, limit: Int, imageOnly: Boolean): ByteArray? {
        var current = URL(address)
        repeat(MAX_REDIRECTS + 1) { hop ->
            if (!isAllowedHost(current.host, imageOnly)) return null
            val connection = current.openConnection() as HttpsURLConnection
            try {
                connection.connectTimeout = CONNECT_TIMEOUT
                connection.readTimeout = READ_TIMEOUT
                connection.instanceFollowRedirects = false
                connection.setRequestProperty(
                    "User-Agent",
                    "LimiarAndroidLauncher/4.0 (weather photo tile; https://github.com/odinwinchester/windows-mobile-launcher)"
                )
                val status = connection.responseCode
                if (status in 300..399) {
                    if (hop == MAX_REDIRECTS) return null
                    val location = connection.getHeaderField("Location") ?: return null
                    current = URL(current, location)
                    if (current.protocol != "https") return null
                    return@repeat
                }
                if (status != HttpsURLConnection.HTTP_OK) return null
                val type = connection.contentType.orEmpty().substringBefore(';').trim()
                if (imageOnly && !type.startsWith("image/")) return null
                val declared = connection.contentLengthLong
                if (declared > limit) return null
                return connection.inputStream.use { input ->
                    val output = ByteArrayOutputStream()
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
                return null
            } finally {
                connection.disconnect()
            }
        }
        return null
    }

    private fun isAllowedHost(host: String, imageOnly: Boolean): Boolean {
        val normalized = host.lowercase()
        return if (imageOnly) normalized == "upload.wikimedia.org" || normalized == "api.openverse.org" || normalized == "images.openverse.org"
        else normalized == "commons.wikimedia.org" || normalized == "api.openverse.org"
    }

    private fun isDecodableImage(bytes: ByteArray): Boolean = runCatching {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSize(96, 96)
        }
        bitmap.recycle()
        true
    }.getOrDefault(false)

    private fun plainText(value: String): String =
        Html.fromHtml(value, Html.FROM_HTML_MODE_LEGACY).toString().trim().take(1000)

    private fun trimCache() {
        val files = directory.walkTopDown().filter { it.isFile && it.extension == "img" }.toList()
        var total = files.sumOf(File::length)
        val byGroup = files.groupBy { WeatherPhotoRules.storedPhotoGroup(it.nameWithoutExtension) }
        // Enforce at most two retained images for each condition in each period.
        byGroup.values.forEach { group ->
            group.sortedByDescending(File::lastModified).drop(2).forEach { file ->
                if (file.isFile) {
                    val bytes = file.length()
                    recordDeletedHash(file.readBytes(), System.currentTimeMillis())
                    if (file.delete()) {
                        total -= bytes
                        File(file.parentFile, "${file.nameWithoutExtension}.json").delete()
                    }
                }
            }
        }
        if (total <= MAX_CACHE_BYTES) return
        val remainingByGroup = directory.walkTopDown()
            .filter { it.isFile && it.extension == "img" }
            .groupingBy { WeatherPhotoRules.storedPhotoGroup(it.nameWithoutExtension) }
            .eachCount().toMutableMap()
        for (file in directory.walkTopDown().filter { it.isFile && it.extension == "img" }.toList().sortedBy(File::lastModified)) {
            if (total <= MAX_CACHE_BYTES) break
            val group = WeatherPhotoRules.storedPhotoGroup(file.nameWithoutExtension)
            val remaining = remainingByGroup[group] ?: 0
            if (!WeatherPhotoRules.canEvictFamilyCopy(remaining)) continue
            val bytes = file.length()
            recordDeletedHash(file.readBytes(), System.currentTimeMillis())
            if (file.delete()) {
                total -= bytes
                File(file.parentFile, "${file.nameWithoutExtension}.json").delete()
                remainingByGroup[group] = remaining - 1
            }
        }
    }

    private fun isAlreadyInLibrary(bytes: ByteArray): Boolean {
        val candidateHash = sha256(bytes)
        return directory.walkTopDown()
            .filter { it.isFile && it.extension == "img" }
            .any { file -> runCatching { sha256(file.readBytes()) == candidateHash }.getOrDefault(false) }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Synchronized
    private fun purgeDeletedHashes(now: Long) {
        val ledger = runCatching { JSONObject(deletedHashesFile.readText()) }.getOrElse { JSONObject() }
        val iterator = ledger.keys()
        val keep = JSONObject()
        while (iterator.hasNext()) {
            val hash = iterator.next()
            val deletedAt = ledger.optLong(hash, 0L)
            if (WeatherPhotoRules.isDeletedHashBlocked(deletedAt, now)) keep.put(hash, deletedAt)
        }
        deletedHashesFile.parentFile?.mkdirs()
        deletedHashesFile.writeText(keep.toString())
    }

    private fun isHashBlocked(bytes: ByteArray, now: Long = System.currentTimeMillis()): Boolean {
        purgeDeletedHashes(now)
        val ledger = runCatching { JSONObject(deletedHashesFile.readText()) }.getOrElse { JSONObject() }
        return WeatherPhotoRules.isDeletedHashBlocked(ledger.optLong(sha256(bytes), 0L), now)
    }

    @Synchronized
    private fun recordDeletedHash(bytes: ByteArray, now: Long) {
        purgeDeletedHashes(now)
        val ledger = runCatching { JSONObject(deletedHashesFile.readText()) }.getOrElse { JSONObject() }
        ledger.put(sha256(bytes), now)
        deletedHashesFile.writeText(ledger.toString())
    }

    private fun categoryDirectory(key: String): File =
        File(directory, key.substringBeforeLast('_', "outros").lowercase())

    private fun imageFile(key: String) = File(categoryDirectory(key), "${safeKey(key)}.img")
    private fun metadataFile(key: String) = File(categoryDirectory(key), "${safeKey(key)}.json")
    private fun attemptFile(key: String) = File(categoryDirectory(key), "${safeKey(key)}.attempt")

    // New keys are scoped to a period (rain_day_1 / rain_night_1).
    // Legacy period-specific starter-pack names are resolved within that period only.
    private fun legacyFile(key: String, extension: String): File? =
        WeatherPhotoRules.legacyKeyForLocalLookup(key)?.let { legacyKey ->
            File(categoryDirectory(legacyKey), "${safeKey(legacyKey)}.$extension")
        }

    /**
     * Resolve older morning/day/sunset assets only inside the daytime pool;
     * nighttime lookups are restricted to night assets.
     */
    private fun findFamilyImage(category: String, period: String, slot: Int): File? {
        val exactName = "${category}_${period}_${slot}"
        val allowedPeriods = if (period == "night") setOf("night") else setOf("morning", "day", "sunset")
        return directory.walkTopDown().firstOrNull { file ->
            if (!file.isFile || file.extension != "img") return@firstOrNull false
            val parts = file.nameWithoutExtension.split('_')
            parts.firstOrNull() == category &&
                (file.nameWithoutExtension == exactName || (parts.size >= 3 && parts[1] in allowedPeriods && parts.last() == slot.toString()))
        }
    }

    private fun compatibleFallbackFiles(key: String): List<File> {
        val category = WeatherPhotoRules.categoryFromKey(key)
        val period = WeatherPhotoRules.periodFromKey(key)
        val slot = WeatherPhotoRules.slotFromKey(key)
        return buildList {
            WeatherPhotoRules.compatibleCategories(category).forEach { family ->
                findFamilyImage(family, period, slot)?.let(::add)
                findFamilyImage(family, period, if (slot == 1) 2 else 1)?.let(::add)
            }
        }.distinct()
    }

    private fun existingImageFile(key: String): File =
        imageFile(key).takeIf(File::isFile)
            ?: findFamilyImage(WeatherPhotoRules.categoryFromKey(key), WeatherPhotoRules.periodFromKey(key), WeatherPhotoRules.slotFromKey(key))
            ?: findFamilyImage(WeatherPhotoRules.categoryFromKey(key), WeatherPhotoRules.periodFromKey(key), if (WeatherPhotoRules.slotFromKey(key) == 1) 2 else 1)
            ?: compatibleFallbackFiles(key).firstOrNull(File::isFile)
            ?: legacyFile(key, "img") ?: imageFile(key)

    private fun existingMetadataFile(key: String): File {
        val image = existingImageFile(key)
        val sibling = File(image.parentFile, image.nameWithoutExtension + ".json")
        return sibling.takeIf(File::isFile) ?: metadataFile(key)
    }

    private fun existingAttemptFile(key: String): File =
        attemptFile(key).takeIf(File::isFile) ?: legacyFile(key, "attempt") ?: attemptFile(key)
    private fun safeKey(key: String) = key.lowercase().replace(Regex("[^a-z0-9_-]"), "_")
    private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun isReusableLicense(value: String): Boolean = WeatherPhotoRules.isReusableLicense(value)

    companion object {
        // Retain old images until quota pressure; refresh cadence lives in WeatherPhotoRules.
        const val RETRY_DELAY = 30 * 60_000L
        private const val CONNECT_TIMEOUT = 4_000
        private const val READ_TIMEOUT = 6_000
        private const val MAX_REDIRECTS = 3
        private const val MAX_CANDIDATES = 4
        private const val API_RESPONSE_LIMIT = 2 * 1024 * 1024
        private const val MAX_IMAGE_BYTES = 2 * 1024 * 1024
        private const val MAX_METADATA_BYTES = 16 * 1024
        // Enough room for one compact image for each of the seven weather families.
        private const val MAX_CACHE_BYTES = 16L * 1024 * 1024
    }
}
