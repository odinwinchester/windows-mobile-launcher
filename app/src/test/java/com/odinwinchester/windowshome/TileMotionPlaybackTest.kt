package com.odinwinchester.windowshome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TileMotionPlaybackTest {
    @Test fun configuredEffectsArePlayedInTheirSavedOrder() {
        val config = TileMotionConfig(
            effects = listOf(TileMotionEffect.SLIDE, TileMotionEffect.DIAGONAL, TileMotionEffect.FADE),
            intervalMillis = 1_000,
            durationMillis = 500
        )
        val playback = TileMotionPlayback("mail", config)

        assertEquals(TileMotionEffect.SLIDE, playback.sample(0).effect)
        assertEquals(TileMotionEffect.SLIDE, playback.sample(1_000).effect)
        assertEquals(TileMotionEffect.DIAGONAL, playback.sample(1_500).effect)
        assertEquals(TileMotionEffect.FADE, playback.sample(3_000).effect)
        assertEquals(TileMotionEffect.SLIDE, playback.sample(4_500).effect)
    }

    @Test fun intervalAndDurationAreIndependentAndProgressIsEased() {
        val config = TileMotionConfig(
            effects = listOf(TileMotionEffect.ZOOM),
            intervalMillis = 2_000,
            durationMillis = 1_000
        )
        val playback = TileMotionPlayback("photos", config)

        val waiting = playback.sample(1_999)
        assertEquals(0f, waiting.progress, 0f)
        assertEquals(1L, waiting.waitMillis)
        assertFalse(waiting.isTransitioning)

        val middle = playback.sample(2_500)
        assertEquals(.5f, middle.progress, .0001f)
        assertTrue(middle.isTransitioning)
        assertEquals(16L, middle.waitMillis)

        val almostSettled = playback.sample(2_999)
        assertTrue(almostSettled.progress > .999f)
        assertTrue(almostSettled.isTransitioning)
        assertFalse(playback.sample(3_000).isTransitioning)
    }

    @Test fun autoDirectionIsStablePerTileAndExplicitDirectionWins() {
        val auto = TileMotionConfig(effects = listOf(TileMotionEffect.SLIDE))
        val first = TileMotionPlayback("mail", auto).sample(1_000)
        val same = TileMotionPlayback("mail", auto).sample(1_000)
        val other = TileMotionPlayback("calendar", auto).sample(1_000)
        assertEquals(first.direction, same.direction)
        assertTrue(first.direction != TileMotionDirection.AUTO)
        assertTrue(other.direction != TileMotionDirection.AUTO)

        val explicit = TileMotionPlayback("mail", auto.copy(direction = TileMotionDirection.DOWN_RIGHT))
        assertEquals(TileMotionDirection.DOWN_RIGHT, explicit.sample(1_000).direction)
    }

    @Test fun configuredEffectsProduceDistinctVisibleTransforms() {
        val slide = TileMotionSample(TileMotionEffect.SLIDE, TileMotionDirection.LEFT, 0, .5f, 16, true)
        val slideTransform = TileMotionTransform.calculate(slide, 100f, 80f)
        assertEquals(-50f, slideTransform.translationX, .001f)

        val fade = TileMotionSample(TileMotionEffect.FADE, TileMotionDirection.DOWN, 0, .4f, 16, true)
        assertEquals(.4f, TileMotionTransform.calculate(fade, 100f, 80f).alpha, .001f)

        val zoom = TileMotionSample(TileMotionEffect.ZOOM, TileMotionDirection.AUTO, 0, .5f, 16, true)
        assertEquals(.86f, TileMotionTransform.calculate(zoom, 100f, 80f).scaleX, .001f)

        val flip = TileMotionSample(TileMotionEffect.FLIP, TileMotionDirection.AUTO, 0, .5f, 16, true)
        assertEquals(90f, TileMotionTransform.calculate(flip, 100f, 80f).rotationY, .001f)
    }

    @Test fun multicolorThemeMapsEveryMovementToOneSolidLumiaColor() {
        assertEquals(0xff60a917.toInt(), multicolorEffectFaceColor(TileMotionEffect.FLIP))
        assertEquals(0xffaa00ff.toInt(), multicolorEffectFaceColor(TileMotionEffect.PEEK))
        assertEquals(0xff0050ef.toInt(), multicolorEffectFaceColor(TileMotionEffect.CYCLE))
        assertEquals(0xfffa6800.toInt(), multicolorEffectFaceColor(TileMotionEffect.SLIDE))
        assertEquals(0xff1ba1e2.toInt(), multicolorEffectFaceColor(TileMotionEffect.DIAGONAL))
        assertEquals(0xfff472d0.toInt(), multicolorEffectFaceColor(TileMotionEffect.FADE))
        assertEquals(0xffe51400.toInt(), multicolorEffectFaceColor(TileMotionEffect.ZOOM))
        assertEquals(TileMotionEffect.PEEK, HistoricalEffect.PEEK.asTileMotionEffect())
    }

    @Test fun invalidNegativeElapsedTimeStartsAtTheBeginning() {
        val config = TileMotionConfig(
            effects = listOf(TileMotionEffect.FLIP, TileMotionEffect.PEEK),
            intervalMillis = 1_000,
            durationMillis = 500
        )
        val playback = TileMotionPlayback("tile", config)
        assertEquals(playback.sample(0), playback.sample(-50))
    }
}
