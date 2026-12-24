package io.github.umitkacar.kovanz

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.umitkacar.kovanz.link.Leaving
import io.github.umitkacar.kovanz.settings.DoorOffer
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** With the largest letters on a small phone a question can be read to its end before it is answered. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "tr-rTR-w320dp-h640dp", fontScale = 2f)
class QuestionTextTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private fun draw(window: @Composable () -> Unit) { phone.setContent { InTheLanguageOfTheTexts { HiveTheme(content = window) } }; phone.waitForIdle() }

    @Test fun theQuestionWhoMayOpenTheApp() {
        val answers = mutableListOf<Boolean>()
        draw { DoorOffer { answers += it } }
        phone.readsToTheEnd("Bunu Ayarlar'dan değiştirebilirsiniz.", "Evet, her açılışta sor", "Şimdi değil")
        phone.onNodeWithText("Şimdi değil").performClick()
        assertEquals(listOf(false), answers)
    }

    /** And what is typed at the computer stands there without the signs around it. */
    @Test fun whatGoesWithAPairing() {
        var hasLeft = 0
        draw { Leaving("mac", hasOthers = true, close = {}) { hasLeft++ } }
        phone.readsToTheEnd("Bilgisayarda kovan-app devices telefonlarınızı kimlikleriyle listeler; kovan-app revoke ve o kimlik, telefonun erişimini keser.", "Eşleştirmeyi kaldır", "İptal")
        phone.onNodeWithText("Ona göndermediğiniz mesajlar da silinir.", substring = true).assertExists()
        phone.onNodeWithText("Eşleştirmeyi kaldır").performClick()
        assertEquals(1, hasLeft)
    }
}
