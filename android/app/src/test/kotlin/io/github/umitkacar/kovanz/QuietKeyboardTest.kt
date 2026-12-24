package io.github.umitkacar.kovanz

import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What a keyboard is told when it asks the app about the field in front. */
@RunWith(RobolectricTestRunner::class)
class QuietKeyboardTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private val flag = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING

    @Composable private fun Field() = BasicTextField("", {}, Modifier.testTag("field"))

    private fun told(): EditorInfo {
        phone.onNodeWithTag("field").performClick()
        phone.waitForIdle()
        fun all(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { all(view.getChildAt(it)) } else emptyList()
        return phone.runOnUiThread {
            val told = EditorInfo()
            assertTrue("no field takes letters", all(phone.activity.window.decorView).any { it.onCreateInputConnection(told) != null })
            told
        }
    }

    @Test fun itIsAskedToLearnNothing() {
        phone.setContent { QuietKeyboard { Field() } }
        assertEquals(flag, told().imeOptions and flag)
    }

    /** Else the test above would say nothing. */
    @Test fun aFieldAloneAsksForNothing() {
        phone.setContent { Field() }
        assertEquals(0, told().imeOptions and flag)
    }

    @Test fun whatTheFieldItselfSaysStays() {
        var asked = 0
        phone.setContent { QuietKeyboard { BasicTextField("a", { asked += 1 }, Modifier.testTag("field"), singleLine = true) } }
        val told = told()
        assertTrue("the kind of the field is still told", told.inputType != 0)
        assertEquals(0, asked)
    }
}
