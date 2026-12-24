package io.github.umitkacar.kovanz

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.ComposeTestRule

/** A finger as Android gives it to the window. [flags]: what Android knows about other windows over it. */
internal fun ComposeTestRule.touch(on: SemanticsNodeInteraction, flags: Int) {
    val node = on.fetchSemanticsNode()
    val view = (node.root as RootForTest as ViewRootForTest).view
    val at = node.boundsInRoot.center
    val now = SystemClock.uptimeMillis()
    runOnUiThread {
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val finger = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
            val place = MotionEvent.PointerCoords().apply { x = at.x; y = at.y; pressure = 1f; size = 1f }
            val event = MotionEvent.obtain(now, now + if (action == MotionEvent.ACTION_UP) 20 else 0, action, 1, arrayOf(finger), arrayOf(place), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, flags)
            view.dispatchTouchEvent(event)
            event.recycle()
        }
    }
    waitForIdle()
}
