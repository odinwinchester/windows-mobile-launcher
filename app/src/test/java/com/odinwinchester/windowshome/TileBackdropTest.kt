package com.odinwinchester.windowshome

import org.junit.Assert.assertEquals
import org.junit.Test

class TileBackdropTest {
    @Test fun opacityHasExactEndpointsAndRoundsTheMidpoint() {
        assertEquals(0, backdropAlpha(-20))
        assertEquals(128, backdropAlpha(50))
        assertEquals(255, backdropAlpha(100))
        assertEquals(255, backdropAlpha(120))
    }

    @Test fun explicitModesOverrideAndUnknownValuesInherit() {
        assertEquals(BackdropMode.SOLID, backdropMode(BackdropMode.TRANSPARENT, "SOLID"))
        assertEquals(BackdropMode.PARTITIONED, backdropMode(BackdropMode.PARTITIONED, null))
        assertEquals(BackdropMode.FULL_SCREEN, backdropMode(BackdropMode.SOLID, "FULL_SCREEN"))
        assertEquals(BackdropMode.SOLID, backdropMode(BackdropMode.SOLID, "invalid"))
    }

    @Test fun homeBackgroundChoicesIncludeAndroidWallpaperAndBothPhotoModes() {
        assertEquals(
            listOf(
                BackdropMode.SOLID,
                BackdropMode.TRANSPARENT,
                BackdropMode.PARTITIONED,
                BackdropMode.FULL_SCREEN
            ),
            homeBackdropChoices.map { it.first }
        )
        assertEquals("Plano de fundo do Android", homeBackdropChoices[1].second)
        assertEquals(true, usesSystemWallpaper(BackdropMode.TRANSPARENT))
        assertEquals(false, usesSystemWallpaper(BackdropMode.SOLID))
        assertEquals(false, usesSystemWallpaper(BackdropMode.PARTITIONED))
        assertEquals(false, usesSystemWallpaper(BackdropMode.FULL_SCREEN))
    }

    @Test fun photoUsesOneUndistortedCropForEveryTile() {
        val wide = photoFrame(800, 400, 600, 900)
        assertEquals(PhotoFrame(-600f, 0f, 1200f, 900f), wide)
        val portrait = photoFrame(300, 600, 600, 800)
        assertEquals(PhotoFrame(0f, -200f, 600f, 1000f), portrait)
    }
}
