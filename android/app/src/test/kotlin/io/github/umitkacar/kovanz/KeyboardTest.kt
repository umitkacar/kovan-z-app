package io.github.umitkacar.kovanz

import android.app.Application
import android.content.ComponentName
import android.view.WindowManager.LayoutParams
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A test phone has no keyboard, so what is held here is the word to Android that keeps a page from moving up twice (seen in the walk of 24 December). */
@RunWith(RobolectricTestRunner::class)
class KeyboardTest {
    @Test fun androidDoesNotMoveTheWindowForTheKeyboard() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val mode = app.packageManager.getActivityInfo(ComponentName(app, MainActivity::class.java), 0).softInputMode
        assertEquals(LayoutParams.SOFT_INPUT_ADJUST_RESIZE, mode and LayoutParams.SOFT_INPUT_MASK_ADJUST)
    }
}
