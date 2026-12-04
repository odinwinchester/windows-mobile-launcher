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
            assertEquals(symbol, MetroSymbols.symbolFor(name, AppIconStyle.MINIMAL, true))
        }
    }

    @Test fun unknownPackagesAndLookalikesKeepAndroidIcons() {
        assertNull(MetroSymbols.symbolFor("example.calendar", AppIconStyle.METRO, true))
        assertNull(MetroSymbols.symbolFor("com.android.chrome.copy", AppIconStyle.MINIMAL, true))
    }

    @Test fun defaultStyleUsesLumiaAndMinimalStyleKeepsMonochromeSymbolMapping() {
        assertEquals(AppIconStyle.METRO, AppIconStyle.default)
        assertEquals("Minimalista monocromático", AppIconStyle.MINIMAL.label)
        assertEquals(IconChoice(false, MetroSymbol.MAIL),
            iconChoice(AppIconStyle.default, "CLOCK", MetroSymbol.MAIL))
        assertEquals(IconChoice(false, MetroSymbol.MAIL),
            iconChoice(AppIconStyle.MINIMAL, null, MetroSymbol.MAIL))
        assertEquals(IconChoice(false, null),
            iconChoice(AppIconStyle.MINIMAL, null, null))
    }

    @Test fun minimalIconsUseLargerTileAndDrawerScaleWithoutChangingOtherStyles() {
        assertEquals(0.64f, tileAppIconScale(AppIconStyle.MINIMAL))
        assertEquals(0.45f, tileAppIconScale(AppIconStyle.METRO))
        assertEquals(0.45f, tileAppIconScale(AppIconStyle.ANDROID))
        assertEquals(0.45f, tileAppIconScale(AppIconStyle.CUSTOM))
    }

    @Test fun customChoiceAndAndroidOverrideRemainAvailable() {
        assertEquals(IconChoice(false, MetroSymbol.CLOCK),
            iconChoice(AppIconStyle.CUSTOM, "CLOCK", MetroSymbol.MAIL))
        assertEquals(IconChoice(true, null),
            iconChoice(AppIconStyle.CUSTOM, "ANDROID", MetroSymbol.MAIL))
        assertEquals(IconChoice(true, null),
            iconChoice(AppIconStyle.ANDROID, "CLOCK", MetroSymbol.MAIL))
        assertEquals(IconChoice(false, MetroSymbol.MAIL),
            iconChoice(AppIconStyle.CUSTOM, "invalid", MetroSymbol.MAIL))
    }

    @Test fun unknownAppsDoNotRequestOriginalFallbackInMinimalStyle() {
        val matched = MetroSymbols.symbolFor("com.google.android.apps.docs", AppIconStyle.MINIMAL, true)
        assertNull(matched)
        assertEquals(IconChoice(false, null), iconChoice(AppIconStyle.MINIMAL, null, matched))
        assertEquals(IconChoice(true, null), iconChoice(AppIconStyle.METRO, null, matched))
        assertEquals(IconChoice(true, null), iconChoice(AppIconStyle.CUSTOM, "invalid", null))
    }

    @Test fun androidStyleAndOtherProfilesKeepAndroidIcons() {
        assertNull(MetroSymbols.symbolFor("com.google.android.gm", AppIconStyle.ANDROID, true))
        assertNull(MetroSymbols.symbolFor("com.google.android.gm", AppIconStyle.MINIMAL, false))
    }
}
