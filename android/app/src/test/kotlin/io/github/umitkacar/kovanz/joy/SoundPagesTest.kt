package io.github.umitkacar.kovanz.joy

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The two pages about the sounds, with the real store. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS")
class SoundPagesTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val store = SoundStore(app)
    private val heard = mutableListOf<String>()
    private val speaker = object : Speaker {
        override fun load(files: Collection<String>, then: () -> Unit) = then()
        override fun start(file: String, atMs: Long) = true.also { heard += file }
        override fun fade(file: String, overMs: Long) = Unit
        override fun lengthMs(file: String) = 11_550L
    }
    private val sounds = Sounds(speaker, { Surroundings(isInFront = true, isRingerOn = true) }, { store.choice }, { "en" }, { 0 }, { _, _ -> })
    private val choosing = SoundChoosing(sounds, store.choice, { store.choice = it }, { _, _ -> })
    private var opened = 0
    private var closed = 0

    private fun row(text: String) = screen.onNodeWithText(text).performScrollTo()

    @Test fun aChoiceIsMarkedHeardAndStillThereTheNextTime() {
        screen.setContent { SoundPage(choosing, { opened++ }, { closed++ }) }
        row("Evening").assertIsSelected()
        row("Feast").performClick()
        row("Feast").assertIsSelected()
        row("Evening").assertIsNotSelected()
        row("Glass bell").performClick()
        assertEquals(SoundChoice(song = Song.FEAST, set = SoundSet.BELL), SoundStore(app).choice)
        assertEquals(listOf("song-feast-en"), heard.filter { it.startsWith("song") })
    }

    @Test fun whatIsSwitchedOffTakesItsChoicesAlong() {
        screen.setContent { SoundPage(choosing, { opened++ }, { closed++ }) }
        row("Music when the app opens").assertIsOn().performClick()
        row("Music when the app opens").assertIsOff()
        screen.onNodeWithText("Feast").assertDoesNotExist()
        row("The hive calls when an agent needs you").performClick()
        row("Wings").assertExists()
        row("Tap sounds").performClick()
        screen.onNodeWithText("Wings").assertDoesNotExist()
        assertFalse(SoundStore(app).choice.switches.sounds)
    }

    @Test fun theWaysInAndOut() {
        screen.setContent { SoundPage(choosing, { opened++ }, { closed++ }) }
        row("What the bees say").performClick()
        screen.onNodeWithContentDescription("Back").performScrollTo().performClick()
        assertEquals(1 to 1, opened to closed)
    }

    @Test fun everyStateHasHerVoice() {
        screen.setContent { VoicesPage(choosing) { closed++ } }
        for (meaning in listOf("She is at work: a lively buzz.", "Her program has ended: the wings run down.")) row(meaning).performClick()
        assertEquals(listOf("working", "down"), heard.map { it.trimEnd { sign -> sign.isDigit() } })
    }

    @Test @Config(qualifiers = "tr-rTR", fontScale = 2f) fun inTurkishWithLargeLettersEveryRowIsInReach() {
        screen.setContent { SoundPage(choosing, { opened++ }, { closed++ }) }
        for (text in listOf("Akşam", "Şenlik", "Keçe piyano", "Dokunma sesleri", "Arılar ne diyor")) row(text).assertExists()
    }

    /** The name has the whole width: its cell and the mark stand above it. At other sizes they stand beside it. */
    @Test @Config(fontScale = 2f) fun withLargeLettersTheNameHasItsOwnLine() = assertEquals(16f, nameFromTheEdge(), 1f)
    @Test fun withOtherLettersTheNameStandsBesideItsCell() = assertEquals(16f + 38 + 14, nameFromTheEdge(), 1f)
    private fun nameFromTheEdge(): Float {
        screen.setContent { SoundPage(choosing, { opened++ }, { closed++ }) }
        return (screen.onNodeWithText("Evening", useUnmergedTree = true).getUnclippedBoundsInRoot().left - row("Evening").getUnclippedBoundsInRoot().left).value
    }
}
