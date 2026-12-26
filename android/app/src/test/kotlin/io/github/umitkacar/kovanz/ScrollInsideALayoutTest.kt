package io.github.umitkacar.kovanz

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * "performMeasureAndLayout called during measure layout": a list that is told to scroll measures at once, and inside a layout that is refused.
 * The first rule of the Compose tests goes on with a coroutine on the spot, also there. The dispatcher of a phone posts it, so it waits for the end.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w400dp-h800dp")
class ScrollInsideALayoutTest {
    @get:Rule val screen = createComposeRule()
    private val list = LazyListState()
    private var height by mutableStateOf(300.dp)

    /** The list scrolls because its height has changed, which is said in the middle of a layout. */
    private fun scrollsWhileItIsLaidOut(by: CoroutineContext) {
        screen.setContent {
            val scope = rememberCoroutineScope()
            LazyColumn(Modifier.height(height).onSizeChanged { scope.launch(by) { list.scrollToItem(9) } }, list) { items(50) { Box(Modifier.size(50.dp)) } }
        }
        screen.waitForIdle()
        height = 200.dp
        screen.waitForIdle()
    }

    @Test
    fun withTheDispatcherOfAPhoneItWaitsForTheEndOfTheLayout() {
        scrollsWhileItIsLaidOut(AndroidUiDispatcher.Main)
        assertEquals(9, list.firstVisibleItemIndex)
    }

    /** If this one is red, the rule has changed, and what is written above is no reason any more. */
    @Test
    fun theRuleOfTheTestsGoesOnInTheMiddleOfIt() {
        val wrong = assertThrows(IllegalArgumentException::class.java) { scrollsWhileItIsLaidOut(EmptyCoroutineContext) }
        assertTrue(wrong.withItsWay(), "during measure layout" in wrong.message.orEmpty())
    }
}
