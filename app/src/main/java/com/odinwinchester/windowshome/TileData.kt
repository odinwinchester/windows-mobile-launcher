package com.odinwinchester.windowshome

import android.Manifest
import android.app.Notification
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.service.notification.NotificationListenerService
import android.util.LruCache
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

data class Appointment(val title: String, val start: Instant, val end: Instant, val allDay: Boolean)
data class Notice(val packageName: String, val profile: Long, val summary: String?)

object NoticeFeed {
    @Volatile var items: List<Notice> = emptyList()
        private set
    @Volatile var connected: Boolean = false
        private set
    var changed: (() -> Unit)? = null

    fun publish(active: List<Notice>, available: Boolean) {
        items = active
        connected = available
        changed?.invoke()
    }
}

class TileNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() = refresh()
    override fun onListenerDisconnected() = NoticeFeed.publish(emptyList(), false)
    override fun onNotificationPosted(sbn: android.service.notification.StatusBarNotification) = refresh()
    override fun onNotificationRemoved(sbn: android.service.notification.StatusBarNotification) = refresh()
    override fun onDestroy() {
        NoticeFeed.publish(emptyList(), false)
        super.onDestroy()
    }

    private fun refresh() {
        val visible = runCatching { activeNotifications?.toList().orEmpty() }.getOrDefault(emptyList())
        val safe = visible.filter {
            it.packageName != packageName && it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0
        }.map {
            val n = it.notification
            // Public notifications or their explicitly supplied public version are the only text shown.
            val public = if (n.visibility == Notification.VISIBILITY_PUBLIC) n
            else if (n.visibility != Notification.VISIBILITY_SECRET) n.publicVersion else null
            val profile = getSystemService(android.os.UserManager::class.java)?.getSerialNumberForUser(it.user) ?: -1L
            Notice(it.packageName, profile, public?.extras?.getCharSequence(Notification.EXTRA_TITLE)
                ?.toString()?.take(80)?.takeIf(String::isNotBlank))
        }
        NoticeFeed.publish(safe, true)
    }
}

object TileTime {
    fun untilNextMinute(now: Long): Long = 60_000 - Math.floorMod(now, 60_000L)
    fun isUpcoming(end: Instant, now: Instant) = end.isAfter(now)
    fun date(time: ZonedDateTime): String = time.format(DateTimeFormatter.ofPattern("EEEE, d MMM"))
}

object TilePresentation {
    fun emptyMessage(kind: Kind, accessible: Boolean): String = when (kind) {
        Kind.PEOPLE -> if (accessible) "Sem retratos disponíveis" else "Autorizar contatos"
        Kind.PHOTOS -> "Escolher fotos"
        Kind.CALENDAR -> if (accessible) "Sem próximos eventos" else "Autorizar agenda"
        Kind.NOTIFICATIONS -> if (accessible) "Sem notificações ativas" else "Autorizar acesso"
        Kind.WEATHER -> "Definir localidade"
        else -> kind.title
    }
}

class TileData(private val context: Context, private val changed: () -> Unit) {
    private val executor = Executors.newSingleThreadExecutor()
    // Weather network work must never queue behind contacts, calendar, or photo decoding.
    // Keep network downloads separate from local image decoding so a slow request
    // can never hold up a cached weather photo that is ready to display.
    private val weatherExecutor = Executors.newSingleThreadExecutor()
    private val weatherImageExecutor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    // Keep personal/contact imagery separate from the weather library: gallery
    // churn must not evict the weather tile's currently displayed photograph.
    private val images = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val weatherImages = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val pending = mutableSetOf<String>()
    private val missing = mutableSetOf<String>()
    private val weatherMissing = mutableSetOf<String>()
    private val weatherPhotos = WeatherPhotoCache(context)
    private var observing = false
    private var closed = false
    private var generation = 0
    private var requested = emptySet<Kind>()
    private var selectedPhotos = emptyList<Uri>()
    private val refreshObserver = Runnable { refresh(requested, selectedPhotos) }
    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) {
            // Do not flush decoded bitmaps on every provider notification. A
            // refresh may update the data model, but the visible image stays
            // available while any replacement is decoded.
            missing.clear()
            main.removeCallbacks(refreshObserver)
            main.postDelayed(refreshObserver, 240)
        }
    }

    var portraits: List<Uri> = emptyList()
        private set
    var appointments: List<Appointment> = emptyList()
        private set

    fun allowed(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun refresh(kinds: Set<Kind>, photos: List<Uri>) {
        requested = kinds
        selectedPhotos = photos
        val current = ++generation
        val contacts = Kind.PEOPLE in kinds && allowed(Manifest.permission.READ_CONTACTS)
        val calendar = Kind.CALENDAR in kinds && allowed(Manifest.permission.READ_CALENDAR)
        if (!contacts) {
            portraits = emptyList()
            images.snapshot().keys.filter { it.startsWith("person:") }.forEach(images::remove)
            missing.removeAll { it.startsWith("person:") }
        }
        if (!calendar) appointments = emptyList()
        if (observing) {
            context.contentResolver.unregisterContentObserver(observer)
            observing = false
        }
        if (Kind.PHOTOS in kinds) {
            photos.forEach { observe(it, false) }
        }
        if (contacts || calendar) {
            if (contacts) observe(ContactsContract.Contacts.CONTENT_URI, true)
            if (calendar) observe(CalendarContract.Events.CONTENT_URI, true)
            executor.execute {
                val people = if (contacts) runCatching(::loadPortraits).getOrDefault(emptyList()) else emptyList()
                val events = if (calendar) runCatching(::loadAppointments).getOrDefault(emptyList()) else emptyList()
                main.post {
                    if (generation == current) {
                        portraits = people
                        appointments = events
                        changed()
                    }
                }
            }
        }
    }

    private fun observe(uri: Uri, descendants: Boolean) {
        val registered = runCatching {
            context.contentResolver.registerContentObserver(uri, descendants, observer)
        }.isSuccess
        observing = observing || registered
    }

    private fun loadPortraits(): List<Uri> = buildList {
        context.contentResolver.query(ContactsContract.Contacts.CONTENT_URI,
            arrayOf(ContactsContract.Contacts.PHOTO_THUMBNAIL_URI),
            "${ContactsContract.Contacts.PHOTO_THUMBNAIL_URI} IS NOT NULL", null,
            ContactsContract.Contacts.DISPLAY_NAME_PRIMARY)?.use { cursor ->
            while (size < 48 && cursor.moveToNext()) cursor.getString(0)?.let { add(Uri.parse(it)) }
        }
    }

    private fun loadAppointments(): List<Appointment> = buildList {
        val now = System.currentTimeMillis()
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, now)
        ContentUris.appendId(builder, now + 7 * 86_400_000L)
        context.contentResolver.query(builder.build(),
            arrayOf("title", "begin", "end", "allDay", "accessLevel", "eventStatus"), "visible=1", null, "begin ASC")?.use { cursor ->
            while (size < 12 && cursor.moveToNext()) {
                if (cursor.getLong(2) <= now || cursor.getInt(5) == CalendarContract.Events.STATUS_CANCELED) continue
                val access = cursor.getInt(4)
                val title = if (access == CalendarContract.Events.ACCESS_PRIVATE ||
                    access == CalendarContract.Events.ACCESS_CONFIDENTIAL) "Compromisso privado" else cursor.getString(0)?.takeIf(String::isNotBlank) ?: "Compromisso"
                add(Appointment(title, Instant.ofEpochMilli(cursor.getLong(1)), Instant.ofEpochMilli(cursor.getLong(2)),
                    cursor.getInt(3) == 1))
            }
        }
    }

    fun image(uri: Uri, pixels: Int, person: Boolean = false): Bitmap? {
        if (closed || (person && !allowed(Manifest.permission.READ_CONTACTS))) return null
        val edge = pixels.coerceIn(80, 600)
        val key = "${if (person) "person:" else "image:"}$uri:$edge"
        images.get(key)?.let { return it }
        if (key in missing || !pending.add(key)) return null
        executor.execute {
            val bitmap = runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                    val sample = (maxOf(info.size.width, info.size.height) / edge).coerceAtLeast(1)
                    decoder.setTargetSampleSize(sample)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }.getOrNull()
            main.post {
                pending.remove(key)
                // Image decoding remains valid across Activity pause/resume;
                // the shared data generation only guards contact/calendar loads.
                if (!closed) {
                    if (bitmap != null) images.put(key, bitmap) else missing += key
                    changed()
                }
            }
        }
        return null
    }


    /** Prepares up to two images for each of the forecast's most frequent weather conditions. */
    fun prepareWeatherPhotos(plan: List<WeatherPhotoConditionPlan>) {
        if (closed || plan.isEmpty()) return
        weatherExecutor.execute {
            weatherPhotos.prepare()
            var searches = 0
            for (condition in plan) {
                for (key in condition.imageKeys) {
                    if (closed) return@execute
                    if (weatherPhotos.needsRefresh(key)) {
                        if (searches > 0) {
                            try {
                                Thread.sleep(1_500)
                            } catch (_: InterruptedException) {
                                Thread.currentThread().interrupt()
                                return@execute
                            }
                        }
                        val downloaded = weatherPhotos.refresh(key)
                        searches++
                        if (downloaded) main.post {
                            if (!closed) {
                                val prefix = "weather:$key:"
                                weatherImages.snapshot().keys.filter { it.startsWith(prefix) }
                                    .forEach(weatherImages::remove)
                                weatherMissing.removeAll { it.startsWith(prefix) }
                                changed()
                            }
                        }
                    }
                }
            }
        }
    }

    /** Decodes only the local library entry; network refreshes run independently. */
    fun weatherPhoto(name: String, pixels: Int): Bitmap? {
        if (closed || name.isBlank()) return null
        val edge = pixels.coerceIn(80, 800)
        val key = "weather:$name:$edge"
        weatherImages.get(key)?.let { return it }
        if (key in weatherMissing || !pending.add(key)) return null
        weatherImageExecutor.execute {
            weatherPhotos.prepare()
            val bitmap = weatherPhotos.cached(name, edge)
            main.post {
                pending.remove(key)
                if (!closed) {
                    if (bitmap != null) weatherImages.put(key, bitmap) else weatherMissing += key
                    changed()
                }
            }
        }
        return null
    }

    fun stop() {
        main.removeCallbacks(refreshObserver)
        generation++
        if (observing) context.contentResolver.unregisterContentObserver(observer)
        observing = false
        // Keep decoded images across Activity pause/resume. Clearing here made
        // every visible tile briefly fall back to its solid color on return.
        missing.clear()
    }

    fun close() {
        closed = true
        stop()
        executor.shutdownNow()
        weatherExecutor.shutdownNow()
        weatherImageExecutor.shutdownNow()
        images.evictAll()
        weatherImages.evictAll()
        weatherMissing.clear()
    }
}

fun Appointment.timeLabel(): String = if (allDay) {
    start.atZone(ZoneId.of("UTC")).format(DateTimeFormatter.ofPattern("d MMM")) + " · dia inteiro"
} else start.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM · HH:mm"))
