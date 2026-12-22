package io.github.remdee13.pavlovtv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class AppCoversTest {
    @Test
    fun fileNameKeepsTheKeyAndAnyFileSystemTakesIt() {
        val key = "com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity"
        val name = AppCovers.fileName(key)
        assertFalse(name.contains('/'))
        assertFalse(name.contains('+'))
        assertEquals(key, AppCovers.keyOf(name))
        assertEquals("ру/ключ", AppCovers.keyOf(AppCovers.fileName("ру/ключ")))
        assertNull(AppCovers.keyOf("meta.json"))
    }

    @Test
    fun cropsTheWidest16by9AroundTheMiddle() {
        // A phone photo held upright: full width, a band from the middle.
        assertEquals(listOf(0, 656, 1080, 607), AppCovers.crop(1080, 1920))
        // A wide panorama: full height, the middle part.
        assertEquals(listOf(680, 0, 1280, 720), AppCovers.crop(2640, 720))
        // Already 16:9.
        assertEquals(listOf(0, 0, 1920, 1080), AppCovers.crop(1920, 1080))
    }

    @Test
    fun decodesBigPicturesSmaller() {
        assertEquals(1, AppCovers.sampleSize(1920, 1080))
        assertEquals(2, AppCovers.sampleSize(4000, 3000))
        assertEquals(1, AppCovers.sampleSize(400, 300))
    }
}
