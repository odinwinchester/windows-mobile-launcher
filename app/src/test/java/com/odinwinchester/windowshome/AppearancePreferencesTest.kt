package com.odinwinchester.windowshome

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppearancePreferencesTest {
    @Test fun defaultAndIndividualColorsKeepTheirPrecedence() {
        val default = 0xff205c57.toInt()
        val global = solidTileColors.first().argb
        val individual = 0xff123456.toInt()
        assertEquals(default, resolveTileColor(null, null, default))
        assertEquals(global, resolveTileColor(null, global, default))
        assertEquals(individual, resolveTileColor(individual, global, default))
    }

    @Test fun selectionIsReadByANewInstanceAndResetRemovesTheOverride() {
        val values = mutableMapOf<String, Any>()
        val store = fakeStore(values)
        assertNull(AppearancePreferences(store).tileColor)
        val blue = 0xff0078d7.toInt()
        AppearancePreferences(store).tileColor = blue
        assertEquals(blue, AppearancePreferences(fakeStore(values)).tileColor)
        val green = 0xff018574.toInt()
        AppearancePreferences(store).tileColor = green
        assertEquals(green, AppearancePreferences(fakeStore(values)).tileColor)
        AppearancePreferences(store).tileColor = null
        assertNull(AppearancePreferences(fakeStore(values)).tileColor)
    }

    @Test fun paletteContainsOnlyDistinctOpaqueColors() {
        assertEquals(solidTileColors.size, solidTileColors.map { it.argb }.distinct().size)
        solidTileColors.forEach { assertEquals(255, it.argb ushr 24) }
    }

    @Test fun accentForegroundKeepsTheDefaultAndMeetsContrastOnDarkSurfaces() {
        val fallback = 0xffa4f1e0.toInt()
        assertEquals(fallback, accentForeground(null, fallback))
        val launchBackground = 0xff15191f.toInt()
        for (color in solidTileColors) {
            val foreground = accentForeground(color.argb, fallback)
            val contrast = (luminance(foreground) + 0.05) / (luminance(launchBackground) + 0.05)
            org.junit.Assert.assertTrue(color.name, contrast >= 4.5)
        }
    }

    @Test fun colorResetPreservesGeometryAndSpecializedContent() {
        val original = Kind.entries.mapIndexed { index, kind ->
            Tile(kind = kind, cell = Cell(0, index * 2), color = 0xff123456.toInt(), image = "content://image")
        }
        val reset = resetThemedTileColors(original)
        assertEquals(original, reset.zip(original).map { (new, old) -> new.copy(color = old.color) })
        assertEquals(listOf(Kind.PEOPLE, Kind.PHOTOS, Kind.WEATHER),
            reset.filter { it.color != null }.map(Tile::kind))
    }

    @Test fun changingGlobalOpacityClearsOldOverridesAndAllowsNewIndividualValues() {
        val values = mutableMapOf<String, Any>()
        val prefs = AppearancePreferences(fakeStore(values))
        prefs.setOpacity(null, 35)
        prefs.setOpacity("tile-a", 82)
        prefs.setOpacity(null, 48)

        val reopened = AppearancePreferences(fakeStore(values))
        assertEquals(48, reopened.opacity())
        assertEquals(48, reopened.opacity("tile-a"))
        assertEquals(48, reopened.opacity("tile-b"))

        reopened.setOpacity("tile-a", 82)
        val customized = AppearancePreferences(fakeStore(values))
        assertEquals(82, customized.opacity("tile-a"))
        assertEquals(48, customized.opacity("tile-b"))
    }

    @Test fun bothPickersUseTheExactMicrosoftColorsAndKeepTheLimiarColors() {
        val expectedRgb = listOf(
            0xa4c400, 0x60a917, 0x008a00, 0x00aba9, 0x1ba1e2, 0x0050ef, 0x6a00ff, 0xaa00ff,
            0xf472d0, 0xd80073, 0xa20025, 0xe51400, 0xfa6800, 0xf0a30a, 0xe3c800, 0x825a2c,
            0x6d8764, 0x647687, 0x76608a, 0xa0522d,
            0xffffff, 0xe5e5e5, 0x00a4ef, 0x00bcf2, 0x2d89ef, 0x2b5797, 0x00188f, 0x00b7c3,
            0x00cc6a, 0x00a300, 0x008272, 0x7fba00, 0xff8c00, 0xf7630c, 0xff5722, 0xda3b01,
            0x0063b1, 0x007c91, 0x107c10, 0x537900, 0xe81123, 0xc44e00, 0x927200, 0xe3008c,
            0x744da9, 0xa80072, 0x767676, 0x000000
        )
        val saved = 0xff123456.toInt()
        val expected = listOf(null) + expectedRgb.map { it or (0xff shl 24) } + saved
        assertEquals(expected, globalTileColors(saved).map { it.second })
        assertEquals(expected, individualTileColors(saved).map { it.second })
    }

    @Test fun brightAndPreviouslySavedColorsRoundTripWithoutChangingBackdropSettings() {
        val values = mutableMapOf<String, Any>()
        val preferences = AppearancePreferences(fakeStore(values))
        val yellow = 0xffe3c800.toInt()
        val originalYellow = 0xff927200.toInt()
        val tile = Tile(kind = Kind.APP, color = originalYellow)
        preferences.homeBackdrop = BackdropMode.PARTITIONED
        preferences.boardPhoto = "content://board"
        preferences.setMode(tile.id, BackdropMode.TRANSPARENT)
        preferences.setOpacity(tile.id, 100)
        preferences.tileColor = yellow

        val reopened = AppearancePreferences(fakeStore(values))
        val restoredTile = TileCodec.decode(TileCodec.encode(listOf(tile))).single()
        assertEquals(yellow, resolveTileColor(null, reopened.tileColor, 0xff313c48.toInt()))
        assertEquals(originalYellow, resolveTileColor(restoredTile.color, reopened.tileColor, yellow))
        assertEquals(BackdropMode.PARTITIONED, reopened.homeBackdrop)
        assertEquals("content://board", reopened.boardPhoto)
        assertEquals(BackdropMode.TRANSPARENT, reopened.mode(tile.id))
        assertEquals(255, backdropAlpha(reopened.opacity(tile.id)))
    }

    @Test fun lightThemePreferencePersistsAndDefaultsToDark() {
        val values = mutableMapOf<String, Any>()
        assertEquals(false, AppearancePreferences(fakeStore(values)).lightTheme)
        AppearancePreferences(fakeStore(values)).lightTheme = true
        assertEquals(true, AppearancePreferences(fakeStore(values)).lightTheme)
        AppearancePreferences(fakeStore(values)).lightTheme = false
        assertEquals(false, AppearancePreferences(fakeStore(values)).lightTheme)
    }

    @Test fun globalHomeBackdropClearsOldPerTileModes() {
        val values = mutableMapOf<String, Any>()
        val prefs = AppearancePreferences(fakeStore(values))
        prefs.setMode("tile-a", BackdropMode.TRANSPARENT)
        prefs.applyHomeBackdrop(BackdropMode.FULL_SCREEN)

        val reopened = AppearancePreferences(fakeStore(values))
        // FULL_SCREEN is legacy; it now migrates to the shared photo across tiles.
        assertEquals(BackdropMode.PARTITIONED, reopened.homeBackdrop)
        assertEquals(BackdropMode.PARTITIONED, reopened.mode("tile-a"))
        assertEquals(BackdropMode.PARTITIONED.name, values["home_backdrop"])
        assertEquals(false, values.containsKey("backdrop:tile-a"))
    }

    @Test fun removingWallpaperPreservesTilePersonalizationAndPersistsBlack() {
        val values = mutableMapOf<String, Any>()
        val prefs = AppearancePreferences(fakeStore(values))
        assertEquals(0xff000000.toInt(), prefs.backgroundColor)
        assertEquals(true, prefs.showSystemWallpaper)
        prefs.homeBackdrop = BackdropMode.PARTITIONED
        prefs.boardPhoto = "content://board"
        prefs.tileColor = 0xff0050ef.toInt()
        prefs.setMode("selected", BackdropMode.TRANSPARENT)
        prefs.setOpacity("selected", 27)
        prefs.removeWallpaper()
        val restored = AppearancePreferences(fakeStore(values))
        assertNull(restored.boardPhoto)
        assertEquals(false, restored.showSystemWallpaper)
        assertEquals(0xff000000.toInt(), restored.backgroundColor)
        assertEquals(0xff0050ef.toInt(), restored.tileColor)
        assertEquals(BackdropMode.PARTITIONED, restored.homeBackdrop)
        assertEquals(BackdropMode.TRANSPARENT, restored.mode("selected"))
        assertEquals(27, restored.opacity("selected"))
    }

    @Test fun settingsTileReplacesAndroidSettingsInPlace() {
        val old = Tile(id = "settings", kind = Kind.APP, app = "0|com.android.settings/.Settings",
            size = Size.WIDE, cell = Cell(1, 3))
        val modern = installSettingsTile(listOf(old), null).single()
        assertEquals(old.id, modern.id)
        assertEquals(old.size, modern.size)
        assertEquals(old.cell, modern.cell)
        assertEquals(LIMIAR_SETTINGS_KEY, modern.app)
        assertEquals(listOf(modern), installSettingsTile(listOf(modern), null))
    }

    @Test fun iconStyleAndOverridesPersistWithoutMixingProfiles() {
        val values = mutableMapOf<String, Any>()
        val primary = "0|com.example/.Main"
        val work = "11|com.example/.Main"
        val prefs = AppearancePreferences(fakeStore(values))
        assertEquals(AppIconStyle.METRO, prefs.iconStyle)
        prefs.iconStyle = AppIconStyle.CUSTOM
        prefs.setCustomIcon(primary, MetroSymbol.BROWSER.name)
        prefs.setCustomIcon(work, AppIconStyle.ANDROID.name)
        val reopened = AppearancePreferences(fakeStore(values))
        assertEquals(AppIconStyle.CUSTOM, reopened.iconStyle)
        assertEquals(MetroSymbol.BROWSER.name, reopened.customIcon(primary))
        assertEquals(AppIconStyle.ANDROID.name, reopened.customIcon(work))
        reopened.setCustomIcon(primary, null)
        assertNull(reopened.customIcon(primary))
        assertEquals(AppIconStyle.ANDROID.name, reopened.customIcon(work))
    }

    private fun luminance(argb: Int): Double {
        fun linear(shift: Int): Double {
            val srgb = ((argb ushr shift) and 255) / 255.0
            return if (srgb <= 0.04045) srgb / 12.92 else Math.pow((srgb + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)
    }

    private fun fakeStore(values: MutableMap<String, Any>): SharedPreferences {
        val editor = proxy(SharedPreferences.Editor::class.java) { self, method, args ->
            when (method) {
                "putInt", "putString", "putBoolean" -> self.also { values[args[0] as String] = args[1] }
                "remove" -> self.also { values.remove(args[0] as String) }
                "apply" -> null
                else -> error(method)
            }
        }
        return proxy(SharedPreferences::class.java) { _, method, args ->
            when (method) {
                "contains" -> values.containsKey(args[0] as String)
                "getAll" -> values.toMap()
                "getInt", "getString", "getBoolean" -> values[args[0] as String] ?: args[1]
                "edit" -> editor
                else -> error(method)
            }
        }
    }

    private fun <T : Any> proxy(type: Class<T>, handler: (Any, String, Array<out Any>) -> Any?): T =
        checkNotNull(type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
            handler(self, method.name, args.orEmpty())
        }))
}
