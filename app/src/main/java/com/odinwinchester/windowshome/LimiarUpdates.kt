package com.odinwinchester.windowshome

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

private const val MAX_APK_BYTES = 64L * 1024 * 1024
private const val APK_MIME = "application/vnd.android.package-archive"
private const val CHECK_INTERVAL = 6 * 60 * 60_000L

internal data class UpdateMetadata(
    val versionCode: Long, val versionName: String, val applicationId: String,
    val size: Long, val sha256: String, val notes: String = ""
) {
    companion object {
        fun parse(source: String, expectedApp: String): UpdateMetadata {
            val json = JSONObject(source)
            val code = json.get("versionCode")
            val size = json.get("size")
            require(code is Int || code is Long)
            require(size is Int || size is Long)
            val result = UpdateMetadata((code as Number).toLong(), json.getString("versionName"),
                json.getString("applicationId"), (size as Number).toLong(), json.getString("sha256"),
                (json.opt("notes") as? String).orEmpty().take(2_000))
            require(result.applicationId == expectedApp && result.versionCode in 1..2_100_000_000L)
            require(result.size in 1..MAX_APK_BYTES && result.sha256.matches(Regex("[a-f0-9]{64}")))
            require(result.versionName.matches(Regex("[A-Za-z0-9][A-Za-z0-9._+-]{0,63}")))
            return result
        }
    }

    fun isNewer(installed: Long) = versionCode > installed

    fun matchesArchive(pkg: String, code: Long, name: String?, installed: Long,
                       archiveSigners: Set<String>, installedSigners: Set<String>): Boolean =
        isNewer(installed) && pkg == applicationId && code == versionCode && name == versionName &&
            installedSigners.isNotEmpty() && archiveSigners == installedSigners
}

private class UnmatchedBytes : Exception()

internal fun verifyUpdateBytes(input: InputStream, output: OutputStream?, metadata: UpdateMetadata,
                               progress: (Int) -> Unit = {}) {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(32 * 1024)
    var size = 0L
    var last = -1
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        size += count
        if (size > metadata.size) throw UnmatchedBytes()
        digest.update(buffer, 0, count)
        output?.write(buffer, 0, count)
        val percent = (size * 100 / metadata.size).toInt()
        if (percent != last) {
            last = percent
            progress(percent)
        }
    }
    if (size != metadata.size || digest.digest().hex() != metadata.sha256) throw UnmatchedBytes()
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 255) }

private const val RELEASE_CHANNEL = "https://github.com/odinwinchester/windows-mobile-launcher/releases"
internal fun updateManifestUrl() = URL("$RELEASE_CHANNEL/latest/download/update.json")
internal fun updateAssetUrl(versionCode: Long): URL {
    require(versionCode in 1..2_100_000_000L)
    return URL("$RELEASE_CHANNEL/download/v$versionCode/Limiar.apk")
}

internal fun allowedUpdateHost(url: URL): Boolean {
    if (url.protocol != "https" || url.userInfo != null || url.ref != null ||
        (url.port != -1 && url.port != 443)) return false
    return when (url.host.lowercase()) {
        "github.com" -> url.query == null &&
            Regex("/odinwinchester/windows-mobile-launcher/releases/(latest/download/update[.]json|download/v[1-9][0-9]{0,9}/(update[.]json|Limiar[.]apk))").matches(url.path)
        "release-assets.githubusercontent.com", "objects.githubusercontent.com",
        "github-releases.githubusercontent.com", "objects-origin.githubusercontent.com" -> true
        else -> false
    }
}

private fun <T> readRelease(initial: URL, consume: (InputStream) -> T): T {
    var url = initial
    repeat(5) {
        require(allowedUpdateHost(url))
        val connection = url.openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8_000
            connection.readTimeout = 12_000
            connection.setRequestProperty("Cache-Control", "no-cache")
            when (connection.responseCode) {
                301, 302, 303, 307, 308 -> url = URL(url, requireNotNull(connection.getHeaderField("Location")))
                200 -> return connection.inputStream.use(consume)
                else -> error("HTTP ${connection.responseCode}")
            }
        } finally {
            connection.disconnect()
        }
    }
    error("Redirecionamentos demais")
}

internal sealed interface UpdateState {
    data object Current : UpdateState
    data class Available(val release: UpdateMetadata) : UpdateState
    data class Downloading(val release: UpdateMetadata, val percent: Int) : UpdateState
    data class Ready(val release: UpdateMetadata) : UpdateState

    fun availableLabel(): String? = (this as? Available)?.release?.versionName
}

internal class LimiarUpdates(private val activity: Activity, private val canPrompt: () -> Boolean,
                             private val changed: (Boolean) -> Unit) {
    private val executor = Executors.newSingleThreadExecutor()
    private val prefs = activity.getSharedPreferences("limiar_updater", Activity.MODE_PRIVATE)
    private var busy = false
    var state: UpdateState = UpdateState.Current
        private set
    private var panel: Dialog? = null
    private var renderPanel: (() -> Unit)? = null

    private fun publish(next: UpdateState) {
        if (state == next) return
        val scheduleChanged = state.availableLabel() != next.availableLabel()
        state = next
        renderPanel?.invoke()
        changed(scheduleChanged)
    }
    private var prompted = 0L
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val periodic = object : Runnable {
        override fun run() {
            checkForUpdate()
            main.postDelayed(this, CHECK_INTERVAL)
        }
    }
    private val archive by lazy { File(activity.cacheDir, UPDATE_APK_FILENAME) }
    @Suppress("DEPRECATION")
    private fun installed(): PackageInfo =
        activity.packageManager.getPackageInfo(activity.packageName, PackageManager.GET_SIGNING_CERTIFICATES)

    private fun metadata() = readRelease(updateManifestUrl()) { stream ->
        // Stream a bounded payload, including when the server omits the length header.
        val result = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            require(result.size() + count <= 16_384)
            result.write(buffer, 0, count)
        }
        UpdateMetadata.parse(result.toString(Charsets.UTF_8.name()), activity.packageName)
    }

    fun start() {
        stop()
        periodic.run()
    }

    fun stop() { main.removeCallbacks(periodic) }

    fun checkForUpdate(manual: Boolean = false) {
        if (busy) return
        val now = System.currentTimeMillis()
        if (!manual && !canCheckAutomatically()) return
        if (!manual && now >= prefs.getLong("last_check", 0) && now - prefs.getLong("last_check", 0) < CHECK_INTERVAL) {
            notifyAvailable()
            return
        }
        prefs.edit().putLong("last_check", now).apply()
        background({
            val current = installed().longVersionCode
            metadata().takeIf { it.isNewer(current) }
        }) done@{ result ->
            if (result.isFailure) {
                if (manual) message("Não foi possível consultar atualizações")
                return@done
            }
            val release = result.getOrNull()
            val ready = state as? UpdateState.Ready
            if (release == null) publish(UpdateState.Current)
            else if (ready?.release != release || !archive.isFile) publish(UpdateState.Available(release))
            if (manual && release == null) message("O Limiar está atualizado")
            notifyAvailable()
        }
    }

    private fun canCheckAutomatically(): Boolean {
        if (activity.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true) return false
        val connection = activity.getSystemService(ConnectivityManager::class.java) ?: return false
        return connection.getNetworkCapabilities(connection.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    private fun notifyAvailable() {
        val update = (state as? UpdateState.Available)?.release ?: return
        if (!canPrompt() || panel?.isShowing == true || update.versionCode <= prompted) return
        prompted = update.versionCode
        Toast.makeText(activity, "Limiar ${update.versionName} disponível em Atualizações", Toast.LENGTH_LONG).show()
    }

    fun show() {
        if (panel?.isShowing == true) return
        val dialog = Dialog(activity, android.R.style.Theme_Material_NoActionBar)
        panel = dialog
        val list = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            val inset = (24 * resources.displayMetrics.density).toInt()
            setPadding(inset, inset * 2, inset, inset)
        }
        fun label(size: Float) = TextView(activity).apply {
            textSize = size
            setTextColor(Color.WHITE)
            list.addView(this)
        }
        fun action(title: String, click: () -> Unit) = Button(activity).apply {
            text = title
            isAllCaps = false
            gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            setTextColor(android.content.res.ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(0xffaaaaaa.toInt(), Color.WHITE)))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xff171717.toInt())
                setStroke(resources.displayMetrics.density.toInt().coerceAtLeast(1), 0xff787878.toInt())
            }
            val inset = (12 * resources.displayMetrics.density).toInt()
            setPadding(inset, inset, inset, inset)
            val params = LinearLayout.LayoutParams(-1, -2).apply { topMargin = inset }
            layoutParams = params
            setOnClickListener { click() }
            list.addView(this)
        }
        label(40f).setText(R.string.updates_title)
        label(17f).text = activity.getString(R.string.updates_installed_version, installed().versionName)
        val remote = label(22f)
        val notes = label(16f)
        val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            list.addView(this)
        }
        val check = action("Verificar atualizações") { checkForUpdate(manual = true) }
        val download = action("Baixar atualização") { (state as? UpdateState.Available)?.let { download(it.release) } }
        val install = action("Instalar atualização") { (state as? UpdateState.Ready)?.let { install(it.release) } }
        action("Voltar") { dialog.dismiss() }
        renderPanel = {
            val snapshot = state
            val release = when (snapshot) {
                is UpdateState.Available -> snapshot.release
                is UpdateState.Downloading -> snapshot.release
                is UpdateState.Ready -> snapshot.release
                UpdateState.Current -> null
            }
            remote.text = when (snapshot) {
                is UpdateState.Downloading -> "Baixando · ${snapshot.percent}%"
                is UpdateState.Ready -> "Pronto para instalar · ${snapshot.release.versionName}"
                is UpdateState.Available -> "Disponível · ${snapshot.release.versionName}"
                UpdateState.Current -> if (busy) "Verificando…" else "Nenhuma atualização disponível"
            }
            val description = release?.notes.orEmpty()
            if (notes.text.toString() != description) notes.text = description
            notes.visibility = if (description.isNotBlank()) View.VISIBLE else View.GONE
            progress.visibility = if (snapshot is UpdateState.Downloading) View.VISIBLE else View.GONE
            if (snapshot is UpdateState.Downloading) progress.progress = snapshot.percent
            check.isEnabled = !busy
            download.visibility = if (snapshot is UpdateState.Available) View.VISIBLE else View.GONE
            download.isEnabled = !busy
            install.visibility = if (snapshot is UpdateState.Ready) View.VISIBLE else View.GONE
            install.isEnabled = !busy
        }
        val background = ImageView(activity).apply {
            setImageResource(R.drawable.updates_background)
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = null
        }
        val shade = View(activity).apply { setBackgroundColor(0x66000000) }
        val content = ScrollView(activity).apply {
            isFillViewport = true
            addView(list)
            setBackgroundColor(Color.TRANSPARENT)
        }
        val root = FrameLayout(activity).apply {
            addView(background, FrameLayout.LayoutParams(-1, -1))
            addView(shade, FrameLayout.LayoutParams(-1, -1))
            addView(content, FrameLayout.LayoutParams(-1, -1))
        }
        dialog.setContentView(root)
        dialog.setOnDismissListener { panel = null; renderPanel = null }
        dialog.show()
        dialog.window?.setLayout(-1, -1)
        renderPanel?.invoke()
    }

    private fun verifyArchive(file: File, update: UpdateMetadata) {
        @Suppress("DEPRECATION")
        val candidate = requireNotNull(activity.packageManager.getPackageArchiveInfo(
            file.path, PackageManager.GET_SIGNING_CERTIFICATES))
        val current = installed()
        fun signers(info: PackageInfo) = info.signingInfo?.apkContentsSigners.orEmpty()
            .map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hex() }.toSet()
        require(update.matchesArchive(candidate.packageName, candidate.longVersionCode, candidate.versionName,
            current.longVersionCode, signers(candidate), signers(current)))
    }

    private fun download(update: UpdateMetadata) {
        if (busy) return
        publish(UpdateState.Downloading(update, 0))
        background({
            val partial = File.createTempFile("limiar-update-", ".apk", activity.cacheDir)
            try {
                readRelease(updateAssetUrl(update.versionCode)) { source ->
                    partial.outputStream().use { target ->
                        verifyUpdateBytes(source, target, update) { percent ->
                            activity.runOnUiThread {
                                if (!activity.isDestroyed && state is UpdateState.Downloading)
                                    publish(UpdateState.Downloading(update, percent))
                            }
                        }
                    }
                }
                verifyArchive(partial, update)
                check(partial.renameTo(archive))
            } finally {
                partial.delete()
            }
        }) { result ->
            if (result.isFailure) {
                publish(UpdateState.Available(update))
                message("Não foi possível baixar ou validar a atualização. Tente novamente.")
            } else publish(UpdateState.Ready(update))
        }
    }

    private fun install(update: UpdateMetadata) {
        if (busy) return
        if (!activity.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(activity).setTitle("Autorizar instalação")
                .setMessage("O Android exige autorização para instalar atualizações pelo Limiar. Depois de concedê-la, pesquise a atualização novamente.")
                .setPositiveButton("Abrir ajustes") { _, _ ->
                    runCatching { activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.fromParts("package", activity.packageName, null))) }
                        .onFailure { message("Ajustes de instalação indisponíveis") }
                }.setNegativeButton("Cancelar", null).show()
            return
        }
        background({
            archive.inputStream().use { verifyUpdateBytes(it, null, update) }
            verifyArchive(archive, update)
        }) { result ->
            if (result.isFailure) {
                publish(UpdateState.Available(update))
                message("Arquivo indisponível ou inválido. Baixe novamente.")
            } else if (panel?.isShowing == true) {
                val uri = Uri.parse("content://${activity.packageName}.updates/$UPDATE_APK_FILENAME")
                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, APK_MIME)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                intent.clipData = ClipData.newRawUri("Atualização do Limiar", uri)
                runCatching { activity.startActivity(intent) }.onFailure { message("Instalador do Android indisponível") }
            }
        }
    }

    private fun <T> background(work: () -> T, done: (Result<T>) -> Unit) {
        busy = true
        renderPanel?.invoke()
        executor.execute {
            val result = runCatching(work)
            activity.runOnUiThread {
                busy = false
                if (!activity.isDestroyed && !activity.isFinishing) {
                    done(result)
                    renderPanel?.invoke()
                }
            }
        }
    }

    private fun message(text: String) {
        if (canPrompt()) Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
    }

    fun close() {
        stop()
        panel?.dismiss()
        executor.shutdownNow()
    }
}
