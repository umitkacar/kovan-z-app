package io.github.umitkacar.kovanz.talk

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.FileLimits
import io.github.umitkacar.kovanz.talk.FileBasket.Attachment
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS")
class FileTrayTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()
    private val limits = FileLimits(mapOf(FileKind.JPEG to 5_000_000L, FileKind.PDF to 10_000_000L), withWords = 4)
    private val pressed = mutableListOf<String>()

    private fun file(name: String, state: Attachment.State, kind: FileKind = FileKind.JPEG) = Attachment(UUID.randomUUID(), name, kind, state)
    private fun show(vararg files: Attachment, canRetry: Boolean = true) = screen.setContent { FileTray(files.toList(), limits, { canRetry }, { pressed += "again ${it.name}" }, { pressed += "away ${it.name}" }) }
    private fun failed(why: PutResult) = Attachment.State.Failed(why)

    @Test fun eachFileSaysWhereItIs() {
        show(file("a.jpg", Attachment.State.Going), file("b.jpg", Attachment.State.There))
        screen.onAllNodesWithTag("file").assertCountEquals(2)
        screen.onNodeWithText("On its way to the computer", substring = true, useUnmergedTree = true).assertExists()
        screen.onNodeWithText("On the computer", useUnmergedTree = true).assertExists()
        screen.onNodeWithContentDescription("Send b.jpg again").assertDoesNotExist()
    }

    /** It stands there from the choice on, so that nobody wonders why the words cannot go; and the person can still think better of it. */
    @Test fun aFileThatIsStillBeingReadSaysSo() {
        show(file("Photo.jpg", Attachment.State.Coming), file("", Attachment.State.Coming, FileKind.OTHER), canRetry = false)
        assertEquals(2, screen.onAllNodesWithText("The phone is reading it", useUnmergedTree = true).fetchSemanticsNodes().size)
        screen.onNodeWithText("File", useUnmergedTree = true).assertExists("the app that has it has not said its name yet")
        screen.onNodeWithText("The agent reads this file. Send only files whose origin you know.").assertDoesNotExist()
        for (name in listOf("Photo.jpg", "File")) screen.onNodeWithContentDescription("Remove $name").performClick()
        assertEquals(listOf("away Photo.jpg", "away "), pressed)
    }

    /** Its place is there in the very step of the choice. Between the two nobody can send the words without it. */
    @Test fun whatWasChosenHasItsPlaceAtOnce() {
        val place = object : FilePlace() {
            override val basket = FileBasket(null, { it }, 0)
            override val mostFiles = 2
            override suspend fun opens() { awaitCancellation() }
        }
        val pages = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                    dispatchResult(requestCode, listOf(Uri.parse("content://photos/1"), Uri.parse("content://photos/2")))
                }
            }
        }
        val later = CoroutineScope(object : CoroutineDispatcher() { override fun dispatch(context: CoroutineContext, block: Runnable) = Unit })
        lateinit var choice: FileChoice
        screen.setContent { CompositionLocalProvider(LocalActivityResultRegistryOwner provides pages) { choice = rememberFileChoice(place, 2, later) } }
        screen.runOnIdle {
            choice.photos()
            assertEquals(listOf("Photo.jpg" to Attachment.State.Coming, "Photo.jpg" to Attachment.State.Coming), place.basket.files.map { it.name to it.state })
        }
    }

    @Test fun whatFailedCanGoAgainOrAway() {
        show(file("a.jpg", failed(PutResult.NoAnswer)))
        screen.onNodeWithContentDescription("Send a.jpg again").assertHasClickAction().performClick()
        screen.onNodeWithContentDescription("Remove a.jpg").performClick()
        assertEquals(listOf("again a.jpg", "away a.jpg"), pressed)
    }

    @Test fun whatCanNeverPassOffersNoSecondTry() {
        show(file("a.pdf", failed(PutResult.TooLong), FileKind.PDF), canRetry = false)
        screen.onNodeWithText("This file is too large. At most 10 MB can be sent.", useUnmergedTree = true).assertExists()
        screen.onNodeWithContentDescription("Send a.pdf again").assertDoesNotExist()
    }

    @Test fun whatTheComputerHasLostIsChosenAnew() {
        show(file("a.jpg", Attachment.State.Lost), canRetry = false)
        screen.onNodeWithText("Remove it and add it again.", useUnmergedTree = true).assertExists()
        screen.onNodeWithContentDescription("Send a.jpg again").assertDoesNotExist()
        screen.onNodeWithContentDescription("Remove a.jpg").performClick()
        assertEquals(listOf("away a.jpg"), pressed)
    }

    /** While the words are on their way nothing beside them changes. */
    @Test fun nothingCanBeTakenAwayWhileTheWordsGo() {
        screen.setContent { FileTray(listOf(file("a.jpg", failed(PutResult.NoAnswer))), limits, { true }, { pressed += "again" }, { pressed += "away" }, isOn = false) }
        for (words in listOf("Send a.jpg again", "Remove a.jpg")) screen.onNodeWithContentDescription(words).assertIsNotEnabled()
    }

    @Test fun aDocumentComesWithAWarningAndAPhotoDoesNot() {
        val warning = "The agent reads this file. Send only files whose origin you know."
        show(file("a.jpg", Attachment.State.There))
        screen.onNodeWithText(warning).assertDoesNotExist()
    }

    @Test fun theWarningStandsUnderADocument() {
        show(file("a.jpg", Attachment.State.There), file("notes.txt", Attachment.State.There, FileKind.TEXT))
        screen.onNodeWithText("The agent reads this file. Send only files whose origin you know.").assertExists()
    }

    /** Whoever made the document chose its name. */
    @Test fun nothingHiddenStandsInAName() {
        show(file("bill\u202Efdp.exe", Attachment.State.There, FileKind.PDF))
        screen.onNodeWithText("bill fdp.exe", useUnmergedTree = true).assertExists()
    }
}
