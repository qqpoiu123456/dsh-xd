package io.github.jackwener.dsh.core.designsystem

import io.github.jackwener.dsh.core.data.Settings
import io.github.jackwener.dsh.core.data.WallpaperKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 聊天背景 defaults and presets: on by an explicit choice only, dimmed so text stays readable. */
class WallpaperTest {
    @Test fun `a fresh install has no background`() {
        val s = Settings()
        assertEquals(WallpaperKind.None, s.wallpaper)
        assertEquals("", s.wallpaperPhoto)
        assertTrue(s.wallpaperDim in 0f..0.8f)
    }

    @Test fun `every preset has a gradient and none is transparent`() {
        for (kind in listOf(WallpaperKind.Night, WallpaperKind.Mist, WallpaperKind.Sand)) {
            for (dark in listOf(true, false)) {
                val colors = WallpaperPresets.colors(kind, dark)
                assertEquals(3, colors.size)
                assertTrue(colors.all { it.alpha > 0.9f })
            }
        }
        assertTrue(WallpaperPresets.colors(WallpaperKind.None, true).isEmpty())
    }

    @Test fun `a preset is tuned per theme, not shared`() {
        assertNotEquals(WallpaperPresets.colors(WallpaperKind.Night, true).first(),
            WallpaperPresets.colors(WallpaperKind.Night, false).first())
    }
}
