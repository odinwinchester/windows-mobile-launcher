package com.odinwinchester.windowshome

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetProviderIdentityTest {
    private fun widget(id: Int) = Tile(
        kind = Kind.APP,
        app = "widget:$id"
    )

    @Test fun sameApplicationCannotBeAddedAsAnotherWidgetInstance() {
        val tiles = listOf(widget(101), widget(202))
        val packages = mapOf(101 to "com.example.clock", 202 to "com.example.calendar")

        assertTrue(
            WidgetProviderIdentity.hasProvider(tiles, "com.example.clock") { packages[it] }
        )
        assertFalse(
            WidgetProviderIdentity.hasProvider(tiles, "com.example.weather") { packages[it] }
        )
    }

    @Test fun ordinaryTilesAndMissingProvidersDoNotBlockAnApplication() {
        val tiles = listOf(
            Tile(kind = Kind.APP, app = "com.example.clock"),
            widget(303)
        )

        assertFalse(
            WidgetProviderIdentity.hasProvider(tiles, "com.example.clock") { null }
        )
        assertFalse(
            WidgetProviderIdentity.hasProvider(tiles, "com.example.calendar") { null }
        )
    }

    @Test fun differentProvidersFromTheSamePackageStillCountAsOneApplication() {
        val tiles = listOf(widget(401), widget(402))
        val packages = mapOf(401 to "com.example.tools", 402 to "com.example.tools")

        assertTrue(
            WidgetProviderIdentity.hasProvider(tiles, "com.example.tools") { packages[it] }
        )
    }
}
