package com.odinwinchester.windowshome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MetroSymbolsTest {
    @Test fun supportedPackagesResolveToTheirOwnCategory() {
        val representatives = mapOf(
            "com.google.android.dialer" to MetroSymbol.PHONE,
            "com.google.android.apps.messaging" to MetroSymbol.MESSAGES,
            "com.google.android.contacts" to MetroSymbol.PEOPLE,
            "com.google.android.calendar" to MetroSymbol.CALENDAR,
            "com.android.camera" to MetroSymbol.CAMERA,
            "com.miui.gallery" to MetroSymbol.PHOTOS,
            "com.miui.player" to MetroSymbol.MUSIC,
            "org.videolan.vlc" to MetroSymbol.VIDEO,
            "com.android.settings" to MetroSymbol.SETTINGS,
            "com.android.chrome" to MetroSymbol.BROWSER,
            "com.android.fileexplorer" to MetroSymbol.FILES,
            "com.google.android.gm" to MetroSymbol.MAIL,
            "com.android.deskclock" to MetroSymbol.CLOCK,
            "com.miui.calculator" to MetroSymbol.CALCULATOR,
            "com.google.android.apps.maps" to MetroSymbol.MAPS,
            "com.android.vending" to MetroSymbol.STORE
        )
        assertEquals(MetroSymbol.entries.toSet(), representatives.values.toSet())
        representatives.forEach { (name, symbol) ->
            assertEquals(symbol, MetroSymbols.symbolFor(name, AppIconStyle.METRO, true))
        }
    }

    @Test fun unknownPackagesAndLookalikesKeepAndroidIcons() {
        assertNull(MetroSymbols.symbolFor("example.calendar", AppIconStyle.METRO, true))
        assertNull(MetroSymbols.symbolFor("com.android.chrome.copy", AppIconStyle.METRO, true))
    }

    @Test fun defaultStyleKeepsOriginalIconsForMappedAndUnmappedPackagesInBothProfiles() {
        assertEquals(AppIconStyle.ANDROID, AppIconStyle.default)
        for (packageName in listOf("com.android.settings", "com.google.android.gm", "com.discord")) {
            assertNull(MetroSymbols.symbolFor(packageName, isCurrentProfile = true))
            assertNull(MetroSymbols.symbolFor(packageName, isCurrentProfile = false))
        }
    }

    @Test fun androidStyleAndOtherProfilesKeepAndroidIcons() {
        assertNull(MetroSymbols.symbolFor("com.google.android.gm", AppIconStyle.ANDROID, true))
        assertNull(MetroSymbols.symbolFor("com.google.android.gm", AppIconStyle.METRO, false))
    }
}
