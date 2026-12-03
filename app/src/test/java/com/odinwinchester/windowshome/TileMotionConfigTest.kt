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
    fun legacyLayoutsDecodeWithoutChangingTheirMotionBehavior() {
        val legacy = """[{"id":"tile-1","kind":"APP","title":"App","size":"MEDIUM","x":0,"y":0,"children":[]}]"""

        val restored = TileCodec.decode(legacy).single()

        assertNull(restored.motion)
        assertNull(TileCodec.decode(TileCodec.encode(listOf(restored))).single().motion)
    }

    @Test
    fun invalidNewMotionSettingsDoNotInvalidateAnOtherwiseValidTile() {
        val invalid = """[{"id":"tile-1","kind":"APP","title":"App","size":"MEDIUM","x":0,"y":0,"children":[],"motion":{"effects":["NOT_AN_EFFECT"]}}]"""

        val restored = TileCodec.decode(invalid).single()

        assertNotNull(restored)
        assertNull(restored.motion)
    }
}
