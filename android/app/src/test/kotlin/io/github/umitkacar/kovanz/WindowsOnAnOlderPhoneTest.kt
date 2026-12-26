package io.github.umitkacar.kovanz

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.umitkacar.kovanz.agents.MoreOfHer
import io.github.umitkacar.kovanz.joy.PhoneOwner
import io.github.umitkacar.kovanz.settings.AppLanguage
import io.github.umitkacar.kovanz.settings.DoorOffer
import io.github.umitkacar.kovanz.settings.LanguageStore
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Before Android 13 the app keeps its language itself. The phone speaks English here and the app Turkish, also in what lies over a page in a window of its own. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [Build.VERSION_CODES.S], qualifiers = "en-rUS-w400dp-h800dp")
class WindowsOnAnOlderPhoneTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private var own by mutableStateOf<Locale?>(Locale.forLanguageTag("tr"))
    private fun draw(window: @Composable () -> Unit) { phone.setContent { InTheLanguageOfTheTexts(own) { HiveTheme(content = window) } }; phone.waitForIdle() }

    @Test fun aMenu() {
        draw { MoreOfHer({}, {}) }
        phone.onNodeWithTag("more").performClick()
        phone.onNodeWithText("Bu klasördeki değişiklikler").assertExists()
        phone.onNodeWithText("Bu ajanı kapat").assertExists()
    }

    @Test fun aQuestionAndItsButtonsAndBackAgain() {
        draw { DoorOffer {} }
        phone.onNodeWithText("Evet, her açılışta sor").assertExists()
        phone.onNodeWithText("Şimdi değil").assertExists()
        own = null
        phone.waitForIdle()
        phone.onNodeWithText("Not now").assertExists()
    }

    /** Android draws this one. It gets its words from the app. */
    @Test fun theQuestionAtTheDoor() {
        fun asked() = PhoneOwner(phone.activity).prompt(R.string.open_the_hive, R.string.opens_only_for_you).run { listOf(title, description).map { it.toString() } }
        assertEquals("as the phone", listOf("Open the hive", "Hive-Z opens only for you."), asked())
        LanguageStore(phone.activity).language = AppLanguage.TURKISH
        assertEquals(listOf("Kovanı aç", "Kovan-Z yalnız size açılır."), asked())
    }
}
