package uk.purrspective.covers

import android.graphics.Color
import java.util.TimeZone
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CoverRulesTest {

    @Test
    fun `cover list decoding skips damaged parts and daily change follows the calendar day`() {
        val covers = HomeCovers
        val list = listOf(HomeCover("a", 0.25f, -1f, 1.5f), HomeCover("b"))
        assertEquals(list, covers.decode(covers.encode(list)))
        assertEquals(listOf("a"), covers.decode("a,NaN,9;;b,1;,0,0").map { it.id })
        assertEquals(HomeCover("a", 0f, 1f), covers.decode("a,NaN,9").single())
        assertEquals(4f, covers.decode("a,0,0,7").single().zoom, 0f)

        val zone = TimeZone.getTimeZone("Asia/Singapore")
        val justBeforeMidnight = 1_798_300_740_000L // 26 Dec 2026, 23:59 in Singapore
        val daily = CoverChange.DAY
        assertTrue(!covers.isDue(daily, justBeforeMidnight - 3_600_000L, justBeforeMidnight, opened = true, zone))
        assertTrue(covers.isDue(daily, justBeforeMidnight, justBeforeMidnight + 120_000L, opened = false, zone))
    }

    @Test
    fun `cover video is cropped and aligned like its still`() {
        fun crop(w: Float, h: Float, aspect: Float, x: Float, y: Float, zoom: Float = 1f) =
            coverCrop(w, h, aspect, HomeCover("c", x, y, zoom))
        // A 2:1 picture in a square view: twice as wide, and the bias picks which part shows.
        assertEquals(CoverCrop(2f, 1f, -50f, 0f), crop(100f, 100f, 2f, 0f, 0f))
        assertEquals(0f, crop(100f, 100f, 2f, -1f, 0f).left, 0.001f)
        assertEquals(-100f, crop(100f, 100f, 2f, 1f, 0f).left, 0.001f)
        // An upright one is taller than a wide view, so it moves up and down instead.
        assertEquals(CoverCrop(1f, 4f, 0f, -300f), crop(200f, 100f, 0.5f, 0f, 1f))
        // Zoomed in, it can move both ways.
        assertEquals(CoverCrop(4f, 2f, -150f, -100f), crop(100f, 100f, 2f, 0f, 1f, zoom = 2f))
    }

    @Test
    fun `dragging a cover follows the finger and stops at its edges`() {
        val cover = HomeCover("c")
        fun drag(from: HomeCover, x: Float, y: Float, zoom: Float = 1f) =
            dragCover(from, 100f, 100f, 2f, x, y, zoom)
        fun left(of: HomeCover) = coverCrop(100f, 100f, 2f, of).left
        assertEquals(-30f, left(drag(cover, 20f, 5f)), 0.01f)
        // It exactly fills the view from top to bottom, so it can't move that way.
        assertEquals(0f, drag(cover, 20f, 5f).alignY, 0.001f)
        assertEquals(0f, left(drag(cover, 500f, 0f)), 0.01f)
        // Pinching keeps the middle in the middle, and stops at 1x and 4x.
        val near = drag(drag(cover, 20f, 0f), 0f, 0f, zoom = 2f)
        assertEquals(2f, near.zoom, 0.001f)
        assertEquals(-110f, left(near), 0.01f)
        assertEquals(4f, drag(near, 0f, 0f, zoom = 9f).zoom, 0.001f)
        assertEquals(1f, drag(near, 0f, 0f, zoom = 0.1f).zoom, 0.001f)
    }

    @Test
    fun `cover height follows the screen between its limits`() {
        fun height(screen: Int, card: Boolean) = homeCoverHeight(screen, card).value
        assertEquals(232f, height(800, false), 0.01f)
        assertEquals(352f, height(800, true), 0.01f)
        assertEquals(220f, height(360, true), 0.01f)
        assertEquals(396f, height(1200, true), 0.01f)
    }

    @Test
    fun `title shade grows with the brightness of the photo`() {
        fun shade(color: Int) = shadeNeeded(IntArray(676) { color })
        assertEquals(0.5f, shade(0xFF101010.toInt()), 0.001f)
        val white = shade(0xFFFFFFFF.toInt())
        assertTrue("white needs $white", white in 0.6f..0.9f)
        assertTrue(shade(0xFF999999.toInt()) < white)
    }

    @Test
    fun `photo colour takes the strongest hue and stays quiet for a grey photo`() {
        fun seed(color: Int) = seedFromPixels(IntArray(676) { if (it % 3 == 0) color else 0xFF888888.toInt() })
        val blue = seed(0xFF2060E0.toInt())
        assertTrue(Color.blue(blue) > Color.red(blue) + 40)
        val grey = seed(0xFF707070.toInt())
        assertTrue(abs(Color.blue(grey) - Color.red(grey)) < 40)
    }
}
