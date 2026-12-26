package uk.purrspective.covers

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
class CoversScreenTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val cover = HomeCover("white")
    private var state by mutableStateOf(CoverState(listOf(cover, HomeCover("other")), showing = cover))
    private var wentBack = false

    private val actions = object : CoverActions {
        override fun add(uris: List<Uri>) = Unit
        override fun show(id: String) = Unit
        override fun move(id: String, toIndex: Int) = Unit
        override fun place(placed: HomeCover) = Unit
        override fun remove(id: String) {
            state = CoverState(emptyList())
        }
        override fun setChange(mode: CoverChange) = Unit
        override fun updateStyle(change: (HomeCoverStyle) -> HomeCoverStyle) {
            state = state.copy(style = change(state.style))
        }
    }

    private fun open() {
        val white = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val loaded = LoadedCover(cover, white.asImageBitmap(), video = null, seed = null, shade = 0.5f, viewAspect = 1f)
        composeRule.setContent {
            CoversScreen(
                state = state,
                loaded = loaded,
                viewAspect = 1.05f,
                files = AppCoverFiles(ApplicationProvider.getApplicationContext()),
                actions = actions,
                onBack = { wentBack = true }
            )
        }
    }

    /** How light the middle of the preview is, from 0 to 1. */
    private fun previewLight(): Float =
        pixelsOf("covers_preview").let { Color.red(it.getPixel(it.width / 2, it.height / 2)) / 255f }

    private fun pixelsOf(tag: String): Bitmap {
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow
        return composeRule.runOnIdle { composeRule.activity.pixels(bounds) }
    }

    @Test
    fun previewStaysInSightAndDarkensWhileTheFingerIsStillDown() {
        open()
        composeRule.onNodeWithTag("home_cover_dim").performScrollTo()
        composeRule.onNodeWithTag("covers_preview").assertIsDisplayed()
        assertEquals(1f, previewLight(), 0.02f)

        val slider = composeRule.onNodeWithTag("home_cover_dim")
        slider.performTouchInput {
            down(center.copy(x = 20f))
            moveTo(center)
            moveTo(centerRight.copy(x = centerRight.x + 100f))
        }
        composeRule.waitForIdle()
        assertTrue("Still ${previewLight()}", previewLight() < 0.5f)
        assertEquals("Saved too early", 0f, state.style.dim, 0f)

        slider.performTouchInput { up() }
        composeRule.runOnIdle { assertEquals(HomeCoverStyle.MAX_DIM, state.style.dim, 0.001f) }

        composeRule.onNodeWithText("Daily").performScrollTo()
        composeRule.onNodeWithTag("covers_preview").assertIsDisplayed()
    }

    @Test
    fun blurSliderHasNoDotsOnItsTrack() {
        open()
        composeRule.onNodeWithTag("home_cover_blur").performScrollTo()
        val track = pixelsOf("home_cover_blur")
        // From just past the handle to just before the rounded end.
        val colours = (track.width / 10 until track.width - 24).map { track.getPixel(it, track.height / 2) }.toSet()
        assertEquals(1, colours.size)
    }

    @Test
    fun removingTheLastCoverKeepsTheScreenOpenWithAWayToAddMore() {
        open()
        composeRule.onNodeWithTag("home_cover_remove").performScrollTo().performClick()
        composeRule.onNodeWithTag("home_cover_dim").assertDoesNotExist()
        composeRule.onNodeWithText("Your cover will show here").assertIsDisplayed()
        composeRule.onNodeWithTag("home_cover_add").assertIsDisplayed()
        composeRule.onNodeWithTag("covers_back_button").performClick()
        composeRule.runOnIdle { assertTrue(wentBack) }
    }

    @Test
    @Config(qualifiers = "w844dp-h390dp-land-xhdpi")
    fun previewAndSlidersFitSideBySideOnItsSide() {
        open()
        composeRule.onNodeWithTag("home_cover_blur").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("covers_preview").assertIsDisplayed()
    }
}
