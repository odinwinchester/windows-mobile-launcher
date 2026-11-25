package com.odinwinchester.windowshome

import android.app.Activity
import android.app.AlertDialog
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
    val size: Long, val sha256: String
) {
    companion object {
        fun parse(source: String, expectedApp: String): UpdateMetadata {
            val json = JSONObject(source)
            val code = json.get("versionCode")
            val size = json.get("size")
            require(code is Int || code is Long)
            require(size is Int || size is Long)
            val result = UpdateMetadata((code as Number).toLong(), json.getString("versionName"),
                json.getString("applicationId"), (size as Number).toLong(), json.getString("sha256"))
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

internal fun verifyUpdateBytes(input: InputStream, output: OutputStream, metadata: UpdateMetadata) {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(32 * 1024)
    var size = 0L
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        size += count
        if (size > metadata.size) throw UnmatchedBytes()
        digest.update(buffer, 0, count)
        output.write(buffer, 0, count)
    }
    if (size != metadata.size || digest.digest().hex() != metadata.sha256) throw UnmatchedBytes()
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 255) }

internal fun allowedUpdateHost(url: URL) = url.protocol == "https" && url.userInfo == null &&
    (url.port == -1 || url.port == 443) && url.host.lowercase() in setOf("drive.google.com", "drive.usercontent.google.com")

private fun <T> readDrive(fileId: String, consume: (InputStream) -> T): T {
    require(fileId.matches(Regex("[A-Za-z0-9_-]{10,128}")))
    var url = URL("https://drive.google.com/uc?export=download&id=$fileId")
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

internal class LimiarUpdates(private val activity: Activity, private val canPrompt: () -> Boolean) {
    private val executor = Executors.newSingleThreadExecutor()
    private val prefs = activity.getSharedPreferences("limiar_updater", Activity.MODE_PRIVATE)
    private var busy = false
    private var available: UpdateMetadata? = null
    private var prompted = 0L
    private val enabled = BuildConfig.UPDATE_METADATA_ID.isNotEmpty() && BuildConfig.UPDATE_APK_ID.isNotEmpty()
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

    private fun metadata() = readDrive(BuildConfig.UPDATE_METADATA_ID) { stream ->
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
        if (enabled) {
            stop()
            periodic.run()
        }
    }

    fun stop() { main.removeCallbacks(periodic) }

    fun checkForUpdate(manual: Boolean = false) {
        if (!enabled) {
            if (manual) message("Canal de atualizações ainda não configurado")
            return
        }
        if (busy) return
        val now = System.currentTimeMillis()
        if (!manual && now >= prefs.getLong("last_check", 0) && now - prefs.getLong("last_check", 0) < CHECK_INTERVAL) {
            showAvailable(false)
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
            available = result.getOrNull()
            if (manual && available == null) message("O Limiar está atualizado")
            showAvailable(manual)
        }
    }

    private fun showAvailable(manual: Boolean) {
        val update = available ?: return
        if (!canPrompt() || (!manual && update.versionCode <= prompted)) return
        prompted = update.versionCode
        AlertDialog.Builder(activity).setTitle("Atualização do Limiar")
            .setMessage("A versão ${update.versionName} está disponível.")
            .setPositiveButton("Baixar") { _, _ -> download(update) }
            .setNegativeButton("Agora não", null).show()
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
            val partial = File.createTempFile("limiar-update-", ".apk", activity.cacheDir)
            try {
                fun fetch(info: UpdateMetadata) {
                    readDrive(BuildConfig.UPDATE_APK_ID) { source ->
                        partial.outputStream().use { verifyUpdateBytes(source, it, info) }
                    }
                    verifyArchive(partial, info)
                }
                try {
                    fetch(update)
                } catch (_: UnmatchedBytes) {
                    // APK and manifest are separate Drive revisions. Refresh once,
                    // but do not silently install a different release than the one selected.
                    require(metadata() == update)
                    fetch(update)
                }
                check(partial.renameTo(archive))
            } finally {
                partial.delete()
            }
        }) { result ->
            if (result.isFailure) message("Arquivo inválido ou publicação em andamento. Tente novamente mais tarde.")
            else if (canPrompt()) {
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
        executor.execute {
            val result = runCatching(work)
            activity.runOnUiThread {
                busy = false
                if (!activity.isDestroyed && !activity.isFinishing) done(result)
            }
        }
    }

    private fun message(text: String) {
        if (canPrompt()) Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
    }

    fun close() {
        stop()
        executor.shutdownNow()
    }
}
