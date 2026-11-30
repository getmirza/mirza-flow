package app.getmirza.keyboard.full

import android.content.Context
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * KS-6: the emoji page's delete key repeats while it is held. Hiding the page while the key is held stops the repeat
 * (the key's UP may never reach a hidden page).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MirzaEmojiDeleteRepeatTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun touch(view: View, action: Int) {
        val event = MotionEvent.obtain(android.os.SystemClock.uptimeMillis(), android.os.SystemClock.uptimeMillis(), action, 0f, 0f, 0)
        view.dispatchTouchEvent(event)
        event.recycle()
    }

    @Test
    fun `KS-6 hiding the emoji page while delete is held stops the repeat`() {
        var deletes = 0
        val panel = MirzaEmojiPanel(
            context = context,
            palette = TopBarPalette.LIGHT,
            onEmoji = {},
            onDelete = { deletes++ },
            onKeys = {},
        )
        val delete = panel.view.let { root -> views(root).filterIsInstance<ImageView>().first { it.contentDescription == tr("پاک کردن", "Delete") } }
        // The page is in a window in the keyboard: a parent gives it layout parameters, as the keyboard does.
        android.widget.FrameLayout(context).addView(panel.view)
        panel.show(height = 600, bottomInset = 0)
        touch(delete, MotionEvent.ACTION_DOWN)
        assertEquals("the first delete on the press", 1, deletes)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        val beforeHide = deletes
        assertEquals("the key repeats while held", true, beforeHide > 1)
        panel.hide()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1000))
        assertEquals("no repeat after the page is hidden", beforeHide, deletes)
    }

    private fun views(v: View): List<View> =
        listOf(v) + if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
}
