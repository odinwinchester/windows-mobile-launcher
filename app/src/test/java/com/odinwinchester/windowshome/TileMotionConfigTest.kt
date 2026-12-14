package com.odinwinchester.windowshome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TileMotionConfigTest {
    @Test
    fun motionSettingsRoundTripWithTileLayout() {
        val config = TileMotionConfig(
            effects = listOf(TileMotionEffect.FADE, TileMotionEffect.DIAGONAL, TileMotionEffect.ZOOM),
            direction = TileMotionDirection.DOWN_RIGHT,
            durationMillis = 900L,
            intervalMillis = 8_000L,
            sharedPhotoHoldMillis = 4_000L,
            photoExitEffects = listOf(TileMotionEffect.SLIDE, TileMotionEffect.FLIP),
            sharedPhotoPauseMillis = 9_000L
        )
        val original = Tile(kind = Kind.APP, title = "Teste", motion = config)

        val restored = TileCodec.decode(TileCodec.encode(listOf(original))).single()

        assertEquals(config, restored.motion)
        assertEquals(original.id, restored.id)
    }

    @Test
    fun geometricColorFaceRoundTripsWithTwoOrMoreColors() {
        val face = TileColorFace(colors = listOf(0xff6a1b9a.toInt(), 0xff3949ab.toInt(), 0xff00897b.toInt()))
        val original = Tile(kind = Kind.APP, title = "Teste", colorFace = face)

        val restored = TileCodec.decode(TileCodec.encode(listOf(original))).single()

        assertEquals(face, restored.colorFace)
    }

    @Test
    fun legacyLayoutsDecodeWithoutChangingTheirMotionOrColorFaceBehavior() {
        val legacy = """[{"id":"tile-1","kind":"APP","title":"App","size":"MEDIUM","x":0,"y":0,"children":[]}]"""

        val restored = TileCodec.decode(legacy).single()

        assertNull(restored.motion)
        assertNull(restored.colorFace)
        val roundTrip = TileCodec.decode(TileCodec.encode(listOf(restored))).single()
        assertNull(roundTrip.motion)
        assertNull(roundTrip.colorFace)
    }

    @Test
    fun invalidNewMotionSettingsDoNotInvalidateAnOtherwiseValidTile() {
        val invalid = """[{"id":"tile-1","kind":"APP","title":"App","size":"MEDIUM","x":0,"y":0,"children":[],"motion":{"effects":["NOT_AN_EFFECT"]}}]"""

        val restored = TileCodec.decode(invalid).single()

        assertNotNull(restored)
        assertNull(restored.motion)
    }

    @Test
    fun legacyAppTilesKeepAutomaticMotionEvenWhenTheyHaveLiveContent() {
        val profiles = Size.entries.mapIndexed { index, size ->
            val tile = Tile(
                id = "legacy-app-$index", kind = Kind.APP, title = "App $index",
                app = "app.$index", size = size
            )
            val resolved = TileMotionPolicy.resolve(tile, canDecorate = true)
            assertNotNull("Missing automatic profile for ${size.label}", resolved)
            assertEquals(TileMotionDirection.AUTO, resolved!!.direction)
            assertEquals(resolved, TileMotionConfig.automaticFor(tile))
            resolved
        }

        val everyEffect = TileMotionEffect.entries.toSet()
        assertTrue("Every supported size must cycle through all seven effects",
            profiles.all { it.effects.toSet() == everyEffect && it.effects.size == everyEffect.size })
        assertTrue("Effect order should be stable but vary by tile ID",
            profiles.map { it.effects }.distinct().size > 1)
        assertTrue("Automatic movement cadence should stay lively but not frantic",
            profiles.all { it.intervalMillis in 5_500L..6_500L })
        assertTrue("Shared-photo rest must be independent of movement cadence",
            profiles.all { it.sharedPhotoPauseMillis == 16_000L })
        assertTrue(profiles.zipWithNext().all { (a, b) -> a.durationMillis < b.durationMillis })

        val smallApp = Tile(kind = Kind.APP, title = "Mail", app = "mail", size = Size.SMALL)
        assertNotNull(TileMotionPolicy.resolve(smallApp, canDecorate = true))
        assertNotNull(TileMotionPolicy.resolve(
            smallApp.copy(motion = TileMotionConfig()),
            canDecorate = true
        ))
        assertNull(TileMotionPolicy.resolve(smallApp, canDecorate = false))

        val calendar = Tile(kind = Kind.CALENDAR)
        assertNull(TileMotionPolicy.resolve(calendar, canDecorate = true))
    }

    @Test
    fun explicitPerTileMotionPreferencesRemainUntouched() {
        val manual = TileMotionConfig(
            effects = listOf(TileMotionEffect.FLIP),
            direction = TileMotionDirection.DOWN_RIGHT,
            durationMillis = 900L,
            intervalMillis = 8_000L
        )
        val tile = Tile(
            id = "manual-mail", kind = Kind.APP, title = "Mail",
            app = "mail", size = Size.SMALL, motion = manual
        )

        assertEquals(manual, TileMotionPolicy.resolve(tile, canDecorate = true))
        assertEquals(listOf(TileMotionEffect.FLIP),
            TileMotionPolicy.resolve(tile, canDecorate = true)!!.effects)
    }

    @Test
    fun automaticMotionOrderIsStableForEachTile() {
        val tile = Tile(id = "mail", kind = Kind.APP, title = "Mail", app = "mail", size = Size.SMALL)
        val first = TileMotionConfig.automaticFor(tile)
        val repeated = TileMotionConfig.automaticFor(tile)
        assertEquals(first, repeated)
        assertEquals(TileMotionEffect.entries.toSet(), first.effects.toSet())
        assertEquals(TileMotionEffect.entries.size, first.effects.size)

        val playback = TileMotionPlayback(tile.id, first)
        first.effects.forEachIndexed { index, effect ->
            assertEquals(effect, playback.sample(index * (first.intervalMillis + first.durationMillis)).effect)
        }
    }


    @Test
    fun legacyMotionConfigKeepsItsCadenceAndGetsIndependentPhotoPause() {
        val legacy = """[{"id":"tile-1","kind":"APP","title":"App","size":"MEDIUM","x":0,"y":0,"children":[],"motion":{"effects":["FLIP"],"interval_ms":7000}}]"""

        val restored = TileCodec.decode(legacy).single().motion!!

        assertEquals(7_000L, restored.intervalMillis)
        assertEquals(16_000L, restored.sharedPhotoPauseMillis)
    }
    
}
