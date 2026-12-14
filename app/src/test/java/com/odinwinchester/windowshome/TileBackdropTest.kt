package com.odinwinchester.windowshome

import org.junit.Assert.assertEquals
import org.junit.Test

class TileBackdropTest {
    @Test fun sharedPhotoRoundUsesOnlyTheSingleGlobalPhotoLayer() {
        assertEquals(true, partitionPhotoVisible(locked = false, sharedPhotoActive = false))
        assertEquals(false, partitionPhotoVisible(locked = false, sharedPhotoActive = true))
        assertEquals(false, partitionPhotoVisible(locked = true, sharedPhotoActive = false))
    }
    @Test fun opacityHasExactEndpointsAndRoundsTheMidpoint() {
        assertEquals(0, backdropAlpha(-20))
        assertEquals(128, backdropAlpha(50))
        assertEquals(255, backdropAlpha(100))
        assertEquals(255, backdropAlpha(120))
    }

    @Test fun explicitModesOverrideAndUnknownValuesInherit() {
        assertEquals(BackdropMode.SOLID, backdropMode(BackdropMode.TRANSPARENT, "SOLID"))
        assertEquals(BackdropMode.PARTITIONED, backdropMode(BackdropMode.PARTITIONED, null))
        assertEquals(BackdropMode.PARTITIONED, backdropMode(BackdropMode.SOLID, "FULL_SCREEN"))
        assertEquals(BackdropMode.SOLID, backdropMode(BackdropMode.SOLID, "invalid"))
    }

    @Test fun homeBackgroundChoicesKeepOnlyColorTransparencyAndSharedTilePhoto() {
        assertEquals(
            listOf(BackdropMode.SOLID, BackdropMode.TRANSPARENT, BackdropMode.PARTITIONED),
            homeBackdropChoices.map { it.first }
        )
        assertEquals("Cor sólida", homeBackdropChoices[0].second)
        assertEquals("Transparência sobre a cor do fundo", homeBackdropChoices[1].second)
        assertEquals("Foto compartilhada nos blocos", homeBackdropChoices[2].second)
        assertEquals(false, usesSystemWallpaper(BackdropMode.TRANSPARENT))
        assertEquals(false, usesSystemWallpaper(BackdropMode.SOLID))
        assertEquals(false, usesSystemWallpaper(BackdropMode.PARTITIONED))
        assertEquals(false, usesSystemWallpaper(BackdropMode.FULL_SCREEN))
    }

    @Test fun boardPhotoAreaCoversViewportAndExpandsForScrollableGrids() {
        assertEquals(900, boardHeightForViewport(900, 420, 100))
        assertEquals(1200, boardHeightForViewport(900, 1200, 100))
        assertEquals(100, boardHeightForViewport(0, 0, 100))
        assertEquals(1, boardHeightForViewport(0, 0, 0))
    }

    @Test fun tileOriginsFollowTheViewportInsteadOfTheScrollableBoard() {
        assertEquals(300, tileViewportTop(3, 100, 0))
        assertEquals(50, tileViewportTop(3, 100, 250))
        assertEquals(-50, tileViewportTop(1, 100, 150))
    }

    @Test fun photoUsesOneUndistortedCropForEveryTile() {
        val wide = photoFrame(800, 400, 600, 900)
        assertEquals(PhotoFrame(-600f, 0f, 1200f, 900f), wide)
        val portrait = photoFrame(300, 600, 600, 800)
        assertEquals(PhotoFrame(0f, -200f, 600f, 1000f), portrait)
    }

    @Test fun sharedPhotoCropStaysAnchoredToViewportWhileTileWindowsMove() {
        val viewportCrop = photoFrame(800, 400, 600, 900)
        assertEquals(PhotoFrame(-600f, 0f, 1200f, 900f), viewportCrop)
        assertEquals(300, tileViewportTop(3, 100, 0))
        assertEquals(50, tileViewportTop(3, 100, 250))
    }

    @Test fun sharedPhotoRoundKeepsOriginalTileColorsFullyOpaque() {
        assertEquals(255, tileFaceAlpha(
            BackdropMode.PARTITIONED, opacity = 20, locked = false, sharedPhotoActive = true
        ))
        assertEquals(255, tileFaceAlpha(
            BackdropMode.TRANSPARENT, opacity = 0, locked = false, sharedPhotoActive = true
        ))
        assertEquals(51, tileFaceAlpha(
            BackdropMode.PARTITIONED, opacity = 20, locked = false, sharedPhotoActive = false
        ))
    }

}
