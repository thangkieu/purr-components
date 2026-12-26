package uk.purrspective.covers

import android.app.Activity
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.robolectric.Shadows.shadowOf

/** What the screen really looks like, or the part of it in [bounds]. Compose's own way waits forever here. */
internal fun Activity.pixels(bounds: Rect? = null): Bitmap {
    val view = window.decorView
    val whole = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    var result = -1
    PixelCopy.request(window, whole, { result = it }, Handler(Looper.getMainLooper()))
    shadowOf(Looper.getMainLooper()).idle()
    assertEquals(PixelCopy.SUCCESS, result)
    if (bounds == null) return whole
    return Bitmap.createBitmap(whole, bounds.left.toInt(), bounds.top.toInt(), bounds.width.toInt(), bounds.height.toInt())
}
