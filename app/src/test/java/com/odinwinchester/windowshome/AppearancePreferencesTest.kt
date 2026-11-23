package com.odinwinchester.windowshome

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppearancePreferencesTest {
    @Test fun globalColorOverridesIndividualAndResetRestoresIt() {
        val default = 0xff205c57.toInt()
        val global = solidTileColors.first().argb
        val individual = 0xff123456.toInt()
        assertEquals(default, resolveTileColor(null, null, default))
        assertEquals(global, resolveTileColor(null, global, default))
        assertEquals(global, resolveTileColor(individual, global, default))
        assertEquals(individual, resolveTileColor(individual, null, default))
    }

    @Test fun selectionIsReadByANewInstanceAndResetRemovesTheOverride() {
        val values = mutableMapOf<String, Int>()
        val store = fakeStore(values)
        assertNull(AppearancePreferences(store).tileColor)
        val blue = 0xff0078d7.toInt()
        AppearancePreferences(store).tileColor = blue
        assertEquals(blue, AppearancePreferences(fakeStore(values)).tileColor)
        AppearancePreferences(store).tileColor = null
        assertNull(AppearancePreferences(fakeStore(values)).tileColor)
    }

    @Test fun paletteContainsOnlyDistinctOpaqueColors() {
        assertEquals(solidTileColors.size, solidTileColors.map { it.argb }.distinct().size)
        solidTileColors.forEach { assertEquals(255, it.argb ushr 24) }
    }

    private fun fakeStore(values: MutableMap<String, Int>): SharedPreferences {
        val editor = proxy(SharedPreferences.Editor::class.java) { self, method, args ->
            when (method) {
                "putInt" -> self.also { values[args[0] as String] = args[1] as Int }
                "remove" -> self.also { values.remove(args[0] as String) }
                "apply" -> null
                else -> error(method)
            }
        }
        return proxy(SharedPreferences::class.java) { _, method, args ->
            when (method) {
                "contains" -> values.containsKey(args[0] as String)
                "getInt" -> values[args[0] as String] ?: args[1]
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
