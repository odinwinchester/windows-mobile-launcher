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
        solidTileColors.forEach {
            org.junit.Assert.assertTrue(it.name, 1.05 / (luminance(it.argb) + 0.05) >= 4.5)
        }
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
                "putInt", "putString" -> self.also { values[args[0] as String] = args[1] }
                "remove" -> self.also { values.remove(args[0] as String) }
                "apply" -> null
                else -> error(method)
            }
        }
        return proxy(SharedPreferences::class.java) { _, method, args ->
            when (method) {
                "contains" -> values.containsKey(args[0] as String)
                "getInt", "getString" -> values[args[0] as String] ?: args[1]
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
