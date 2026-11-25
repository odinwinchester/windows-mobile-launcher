package com.odinwinchester.windowshome

import java.io.ByteArrayOutputStream
import java.net.URL
import java.security.MessageDigest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BetaInfrastructureTest {
    private val app = "com.odinwinchester.windowshome"
    private val bytes = "APK de teste".toByteArray()
    private val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
        "%02x".format(it.toInt() and 255)
    }
    private fun metadata() = JSONObject()
        .put("versionCode", 2).put("versionName", "0.2.0-beta.1").put("applicationId", app)
        .put("size", bytes.size).put("sha256", hash)

    @Test fun metadataRejectsMalformedResponseAndImpossibleValues() {
        for (raw in listOf("<html>", "{}", metadata().put("size", 0).toString(),
            metadata().put("versionCode", "2").toString(), metadata().put("applicationId", "other").toString(),
            metadata().put("sha256", "bad").toString())) {
            assertTrue(runCatching { UpdateMetadata.parse(raw, app) }.isFailure)
        }
    }

    @Test fun onlyHigherVersionsAndExactSignedArchivesAreEligible() {
        val update = UpdateMetadata.parse(metadata().toString(), app)
        assertTrue(update.isNewer(1))
        assertFalse(update.isNewer(2))
        assertFalse(update.isNewer(3))
        fun matches(installed: Long, signer: String, code: Long = 2, pkg: String = app) =
            update.matchesArchive(pkg, code, "0.2.0-beta.1", installed, setOf(signer), setOf("official"))
        assertTrue(matches(1, "official"))
        assertFalse(matches(2, "official"))
        assertFalse(matches(1, "debug"))
        assertFalse(matches(1, "official", code = 3))
        assertFalse(matches(1, "official", pkg = "other"))
    }

    @Test fun downloadDetectsCorruptionWrongLengthAndInterruptedConnection() {
        val update = UpdateMetadata.parse(metadata().toString(), app)
        val target = ByteArrayOutputStream()
        verifyUpdateBytes(bytes.inputStream(), target, update)
        assertArrayEquals(bytes, target.toByteArray())
        for (wrong in listOf(bytes.copyOf(bytes.size - 1), bytes + 0, bytes.reversedArray())) {
            assertTrue(runCatching { verifyUpdateBytes(wrong.inputStream(), ByteArrayOutputStream(), update) }.isFailure)
        }
        val broken = object : java.io.InputStream() { override fun read(): Int = throw java.io.IOException() }
        assertTrue(runCatching { verifyUpdateBytes(broken, ByteArrayOutputStream(), update) }.isFailure)
    }

    @Test fun downloadRedirectsRemainHttpsAndInsideDrive() {
        assertTrue(allowedUpdateHost(URL("https://drive.google.com/uc")))
        assertTrue(allowedUpdateHost(URL("https://drive.usercontent.google.com/download")))
        for (url in listOf("http://drive.google.com", "https://drive.google.com.example.test",
            "https://user@drive.google.com", "https://drive.google.com:444")) assertFalse(allowedUpdateHost(URL(url)))
    }

    @Test fun portableBackupPreservesGeometryAndColorsAndOmitsExternalGrants() {
        val original = Tile(id = "clock", kind = Kind.CLOCK, color = 0xffe3c800.toInt(),
            cell = Cell(0, 3), size = Size.WIDE, image = "content://photo")
        val widget = Tile(id = "widget", kind = Kind.APP, app = "widget:23", cell = Cell(0, 7))
        val backup = LimiarBackup.encode(listOf(original, widget), mapOf(
            "home_opacity" to 50, "board_photo" to "content://board", "icon_style" to "ANDROID"))
        val (layout, appearance) = LimiarBackup.validate(backup)
        assertEquals(listOf(original.copy(image = null)), TileCodec.decode(layout))
        assertEquals(50, appearance.getInt("home_opacity"))
        assertFalse(appearance.has("board_photo"))
        val malformed = JSONObject(backup).put("appearance", JSONObject().put("home_opacity", 200))
        assertTrue(runCatching { LimiarBackup.validate(malformed.toString()) }.isFailure)
    }
}
