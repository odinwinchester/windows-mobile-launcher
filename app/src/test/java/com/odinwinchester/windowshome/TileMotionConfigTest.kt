package com.odinwinchester.windowshome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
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
            photoExitEffects = listOf(TileMotionEffect.SLIDE, TileMotionEffect.FLIP)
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
    fun legacyAppTilesGetAutomaticMotionOnlyWhenTheyHaveNoLiveContent() {
        val legacyApp = Tile(kind = Kind.APP, title = "Mail", app = "mail")

        val automatic = TileMotionPolicy.resolve(legacyApp, canDecorate = true, hasLiveContent = false)
        assertNotNull(automatic)
        assertEquals(TileMotionEffect.entries.toSet(), automatic!!.effects.toSet())
        assertEquals(TileMotionDirection.AUTO, automatic.direction)
        assertNull(TileMotionPolicy.resolve(legacyApp, canDecorate = true, hasLiveContent = true))
        assertNull(TileMotionPolicy.resolve(legacyApp, canDecorate = false, hasLiveContent = false))

        val calendar = Tile(kind = Kind.CALENDAR)
        assertNull(TileMotionPolicy.resolve(calendar, canDecorate = true, hasLiveContent = false))
    }

    @Test
    fun automaticMotionOrderIsStableForEachTile() {
        val first = TileMotionConfig.automaticFor("mail")
        val repeated = TileMotionConfig.automaticFor("mail")
        assertEquals(first, repeated)
        assertEquals(TileMotionEffect.entries.toSet(), first.effects.toSet())

        val playback = TileMotionPlayback("mail", first)
        first.effects.forEachIndexed { index, effect ->
            assertEquals(effect, playback.sample(index * (first.intervalMillis + first.durationMillis)).effect)
        }
    }

}
