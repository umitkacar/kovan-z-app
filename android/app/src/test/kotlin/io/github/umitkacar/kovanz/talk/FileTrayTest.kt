package io.github.umitkacar.kovanz.talk

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.FileLimits
import io.github.umitkacar.kovanz.talk.TalkRoom.Attachment
import java.util.UUID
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
