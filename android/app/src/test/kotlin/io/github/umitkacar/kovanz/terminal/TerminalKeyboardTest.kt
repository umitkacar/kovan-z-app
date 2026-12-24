package io.github.umitkacar.kovanz.terminal

import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class TerminalKeyboardTest {
    private val log = mutableListOf<String>()
    private val keys = object : KeyTaker {
        override fun typed(text: String) { log += text }
        override fun pasted(text: String) { log += "pasted $text" }
        override fun pressed(key: TerminalKey) { log += key.name }
    }
    private val field = EditorInfo()
    private val input = TerminalInput(View(RuntimeEnvironment.getApplication()), keys, field)

    @Test fun theKeyboardIsAskedToHelpWithNothingAndToLearnNothing() {
        assertTrue(field.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0)
        assertEquals(InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, field.inputType and InputType.TYPE_MASK_VARIATION)
        assertEquals(0, field.inputType and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        assertTrue(field.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
        assertEquals("", input.getTextBeforeCursor(20, 0))
    }

    @Test fun eachLetterGoesOnce() {
        input.commitText("ş", 1); input.commitText("1", 1)
        assertEquals(listOf("ş", "1"), log)
    }

    @Test fun aHalfWordGoesWhenItIsFinishedAndNeverChangesAfterwards() {
        input.setComposingText("mer", 1); input.setComposingText("merh", 1)
        assertEquals(emptyList<String>(), log)
        input.commitText("merhaba", 1); input.finishComposingText()
        assertEquals(listOf("merhaba"), log)
        input.setComposingText("ab", 1); input.deleteSurroundingText(1, 0); input.finishComposingText()
        assertEquals("the half word was made shorter, and nothing was taken from the terminal", listOf("merhaba", "a"), log)
        input.setComposingText("lost", 1); input.closeConnection()
        assertEquals("who closes the keyboard has not finished the word", 2, log.size)
    }

    @Test fun severalLinesAtOnceAreAPasteAndNoEnter() {
        input.commitText("one\nrm two\n", 1); input.commitText("\n", 1)
        assertEquals(listOf("pasted one\nrm two\n", "\n"), log)
    }

    @Test fun theOtherKeysOfAKeyboard() {
        input.deleteSurroundingText(2, 0)
        input.performEditorAction(EditorInfo.IME_ACTION_DONE)
        input.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL)); input.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
        input.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        assertEquals(listOf("\u007f", "\u007f", "ENTER", "\u007f", "ENTER"), log)
    }

    @Test fun aKeyboardThatIsPluggedIn() {
        fun down(code: Int, meta: Int = 0) = keys.take(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, code, 0, meta)) { log += "ctrl $it" }
        assertTrue(down(KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON) && down(KeyEvent.KEYCODE_ESCAPE) && down(KeyEvent.KEYCODE_DPAD_UP))
        assertTrue(down(KeyEvent.KEYCODE_A) && down(KeyEvent.KEYCODE_C, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON))
        assertFalse("not for the terminal", down(KeyEvent.KEYCODE_VOLUME_UP) || down(KeyEvent.KEYCODE_BACK) || down(KeyEvent.KEYCODE_SHIFT_LEFT))
        assertEquals(listOf("BACK_TAB", "ESCAPE", "UP", "a", "ctrl c"), log)
    }
}
