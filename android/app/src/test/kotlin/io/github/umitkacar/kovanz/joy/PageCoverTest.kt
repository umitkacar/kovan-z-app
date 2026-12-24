package io.github.umitkacar.kovanz.joy

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** The cover on a real window. What stands in the recent apps is seen on a phone alone. */
@RunWith(RobolectricTestRunner::class)
class PageCoverTest {
    class Page : Activity() {
        lateinit var cover: PageCover
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            cover = PageCover(this, { isAsking }, sdk) { isSideBySide }
            setContentView(TextView(this).apply { text = "a talk" })
        }
    }
    private companion object {
        var isAsking = false
        var isSideBySide = false
        var sdk = 36
    }

    @After fun reset() { isAsking = false; isSideBySide = false; sdk = 36; PageCover.wasInFront = false }

    private val page = lazy { Robolectric.buildActivity(Page::class.java).setup().windowFocusChanged(true) }
    private val cover get() = page.value.get().cover
    private fun hasFocus(has: Boolean) { page.value.windowFocusChanged(has) }
    private fun isSecret() = page.value.get().window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    @Test fun itLiesThereAtOnceAndGoesWithTheFocus() {
        cover.paired(true)
        assertFalse(cover.isCovered)
        hasFocus(false)
        assertTrue(cover.isCovered)
        hasFocus(true)
        assertFalse(cover.isCovered)
    }

    /** Looked at as it is drawn: a cover that is there and too small hides nothing. */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun nothingOfThePageIsSeenBesideIt() {
        cover.paired(true)
        val front = page.value.get().findViewById<ViewGroup>(android.R.id.content)
        front.getChildAt(0).setBackgroundColor(Color.MAGENTA)
        fun seen(): Int {
            val picture = Bitmap.createBitmap(front.width, front.height, Bitmap.Config.ARGB_8888)
            front.draw(Canvas(picture))
            val dots = IntArray(front.width * front.height).also { picture.getPixels(it, 0, front.width, 0, 0, front.width, front.height) }
            return dots.count { it == Color.MAGENTA }
        }
        assertTrue("the page fills the window", seen() > front.width * front.height / 2)
        hasFocus(false)
        assertEquals("dots of the page that are still seen", 0, seen())
    }

    @Test fun unpairingTakesItOff() {
        cover.paired(true)
        hasFocus(false)
        cover.paired(false)
        assertFalse(cover.isCovered)
    }

    @Test fun beforeAnybodyKnowsItCounts() {
        hasFocus(false)
        assertTrue(cover.isCovered)
    }

    @Test fun theQuestionOfTheDoorDoesNotCoverTheDoor() {
        cover.paired(true)
        isAsking = true
        hasFocus(false)
        assertFalse(cover.isCovered)
    }

    @Test fun anOwnDialogLeavesThePageFree() {
        cover.paired(true)
        val dialog = AlertDialog.Builder(page.value.get()).setMessage("sure?").show()
        hasFocus(false)
        assertFalse(cover.isCovered)
        dialog.dismiss()
        hasFocus(true)
        assertFalse(cover.isCovered)
        hasFocus(false)
        assertTrue("without the dialog", cover.isCovered)
    }

    /** Android tells each window by itself that it has lost the focus. */
    private fun AlertDialog.hasFocus(has: Boolean) = ReflectionHelpers.callInstanceMethod<Unit>(window!!.decorView.viewTreeObserver, "dispatchOnWindowFocusChange", ClassParameter.from(Boolean::class.javaPrimitiveType, has))
    private val AlertDialog.isSeen get() = window!!.decorView.alpha > 0f

    /** It lies over the cover, and the recent apps draw it from its own window. How that looks is seen on a phone alone. */
    @Test fun anOwnDialogIsHiddenWithThePageAndComesBackWithTheFocus() {
        cover.paired(true)
        val dialog = AlertDialog.Builder(page.value.get()).setMessage("the text of a task").show()
        hasFocus(false)
        dialog.hasFocus(true)
        assertTrue("while the person reads it", dialog.isSeen)
        dialog.hasFocus(false)
        assertTrue(cover.isCovered)
        assertFalse("in the recent apps", dialog.isSeen)
        dialog.hasFocus(false)
        dialog.hasFocus(true)
        assertFalse(cover.isCovered)
        assertTrue("back at the dialog", dialog.isSeen)
        dialog.hasFocus(false)
        hasFocus(true)
        assertTrue("back at the page first", dialog.isSeen)
    }

    /** The one that is made anew when the phone is turned: the cover of the old one must not take it away. */
    @Test fun thePageOfAnotherActivityIsNotHidden() {
        cover.paired(true)
        val next = Robolectric.buildActivity(Page::class.java).setup().get()
        hasFocus(false)
        assertTrue(cover.isCovered)
        assertEquals(1f, next.window.decorView.alpha)
    }

    /** Nothing is paired: neither the page nor a dialog has anything to hide. */
    @Test fun withoutAComputerNoDialogIsHidden() {
        cover.paired(false)
        val dialog = AlertDialog.Builder(page.value.get()).setMessage("sure?").show()
        hasFocus(false)
        dialog.hasFocus(false)
        assertTrue(dialog.isSeen)
    }

    @Test fun besideAnotherAppItStaysFreeUntilThatEnds() {
        cover.paired(true)
        isSideBySide = true
        hasFocus(false)
        assertFalse(cover.isCovered)
        isSideBySide = false
        cover.modeChanged()
        assertTrue("the half is gone and the focus did not come", cover.isCovered)
    }

    /** The first picture of the app comes before its first focus. */
    @Test fun theStartDoesNotFlash() {
        val start = Robolectric.buildActivity(Page::class.java).setup()
        PageCover.wasInFront = false
        start.get().cover.paired(true)
        assertFalse(start.get().cover.isCovered)
    }

    @Test fun onAndroid10To12EveryScreenshotIsGivenUpWhilePaired() {
        sdk = 31
        assertTrue("before anybody knows", isSecret())
        cover.paired(false)
        assertFalse("the sample", isSecret())
        cover.paired(true)
        assertTrue(isSecret())
        cover.paired(false)
        assertFalse("after unpairing", isSecret())
    }

    @Test fun fromAndroid13OnThePersonsScreenshotsWork() {
        cover.paired(true)
        assertEquals(false, isSecret())
    }
}
