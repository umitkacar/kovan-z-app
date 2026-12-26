package io.github.umitkacar.kovanz

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A page over another one at a real keyboard: the keys go about on the one that is seen, and only there. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h800dp")
class UnderTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private var isOpen by mutableStateOf(false)
    /** Where somebody stood, one after the other. */
    private val stood = mutableListOf<String>()
    private val pressed = mutableListOf<String>()

    @Composable
    private fun Place(name: String) = Box(Modifier.testTag(name).onFocusChanged { if (it.isFocused) stood += name }.clickable { pressed += name }.size(300.dp, 48.dp))

    /** The places of the page above stand lower, so for an arrow those under it are the nearer ones. */
    private fun draw() {
        phone.setContent { Box(Modifier.fillMaxSize()) {
            Under(isOpen) { Column(Modifier.fillMaxSize()) { for (n in 1..4) Place("under $n") } }
            if (isOpen) Box(Modifier.liesAbove()) { Column(Modifier.fillMaxSize().padding(top = 300.dp)) { for (n in 1..3) Place("above $n") } }
        } }
        phone.waitForIdle()
    }
    private fun opens(isWanted: Boolean) { phone.runOnIdle { isOpen = isWanted; stood.clear() }; phone.waitForIdle() }
    private fun key(code: Int, meta: Int = 0) = phone.key(phone.activity.window, code, meta)
    private val above = setOf("above 1", "above 2", "above 3")

    /** Nobody has the focus when a page opens, and the first key has to find a way in. */
    @Test fun tabGoesAboutOnThePageAbove() {
        draw()
        opens(true)
        phone.beginsWithKeys(phone.activity.window)
        repeat(7) { key(KeyEvent.KEYCODE_TAB) }
        assertEquals("$stood", above, stood.toSet())
        repeat(7) { key(KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON) }
        assertEquals("$stood", above, stood.toSet())
        key(KeyEvent.KEYCODE_ENTER)
        assertEquals("the place where they stand", listOf(stood.last()), pressed)
    }

    @Test fun whoeverStoodUnderItGoesOnAbove() {
        draw()
        phone.beginsWithKeys(phone.activity.window)
        phone.goesTo(phone.activity.window, phone.onNodeWithTag("under 3"))
        opens(true)
        key(KeyEvent.KEYCODE_ENTER)
        assertEquals("nothing under it is pressed", emptyList<String>(), pressed.filter { it !in above })
        phone.goesTo(phone.activity.window, phone.onNodeWithTag("above 2"))
        assertEquals("$stood", emptyList<String>(), stood.filter { it !in above })
    }

    @Test fun noArrowLeadsUnderIt() {
        draw()
        opens(true)
        phone.beginsWithKeys(phone.activity.window)
        phone.goesTo(phone.activity.window, phone.onNodeWithTag("above 3"))
        for (code in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN)) repeat(5) { key(code) }
        assertEquals("$stood", above, stood.toSet())
    }

    /** As on every computer: whoever closes a page goes on from where they opened it. */
    @Test fun whoeverComesBackStandsWhereTheyWere() {
        draw()
        phone.beginsWithKeys(phone.activity.window)
        phone.goesTo(phone.activity.window, phone.onNodeWithTag("under 3"))
        opens(true)
        phone.goesTo(phone.activity.window, phone.onNodeWithTag("above 2"))
        opens(false)
        assertTrue("$stood", phone.onNodeWithTag("under 3").isFocused)
        opens(true)
        phone.goesTo(phone.activity.window, phone.onNodeWithTag("above 1"))
        opens(false)
        assertTrue("and once more: $stood", phone.onNodeWithTag("under 3").isFocused)
    }

    @Test fun whenItHasGoneThePageIsThereAgain() {
        draw()
        opens(true)
        phone.beginsWithKeys(phone.activity.window)
        opens(false)
        phone.goesTo(phone.activity.window, phone.onNodeWithTag("under 2"))
        key(KeyEvent.KEYCODE_ENTER)
        assertEquals(listOf("under 2"), pressed)
    }
}
