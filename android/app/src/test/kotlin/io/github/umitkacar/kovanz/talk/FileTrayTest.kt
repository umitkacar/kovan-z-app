package io.github.umitkacar.kovanz.talk

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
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
import io.github.umitkacar.kovanz.share.Pasted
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
import org.robolectric.Robolectric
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
            assertEquals(listOf("Photo 1.jpg" to Attachment.State.Coming, "Photo 2.jpg" to Attachment.State.Coming), place.basket.files.map { it.name to it.state })
        }
    }

    /** The same for what comes out of another app. Its name is not known yet. */
    @Test fun whatWasPastedHasItsPlaceAtOnce() {
        val place = object : FilePlace() {
            override val basket = FileBasket(null, { it }, 0)
            override val mostFiles = 2
            override suspend fun opens() { awaitCancellation() }
        }
        val later = CoroutineScope(object : CoroutineDispatcher() { override fun dispatch(context: CoroutineContext, block: Runnable) = Unit })
        lateinit var choice: FileChoice
        screen.setContent { choice = rememberFileChoice(place, 2, later) }
        screen.runOnIdle {
            choice.takes(Pasted("", listOf(Uri.parse("content://notes/1"), Uri.parse("content://notes/2")), 0), Unit)
            assertEquals(listOf(Attachment.State.Coming, Attachment.State.Coming), place.basket.files.map { it.state })
        }
    }

    /** A picture that lies only in a folder or in a cloud has no place among the photos. It is called as every picture: its own name can say when it was taken. */
    @Test fun aPictureIsChosenOutOfTheFilesToo() {
        Robolectric.buildContentProvider(Cloud::class.java).create("com.example.cloud")
        val place = object : FilePlace() {
            override val basket = FileBasket(null, { it }, 0)
            override val mostFiles = 2
            override suspend fun opens() { awaitCancellation() }
        }
        var kinds = emptyList<Any?>()
        val pages = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                    kinds = (input as Array<*>).toList()
                    dispatchResult(requestCode, listOf(Uri.parse("content://com.example.cloud/IMG_20261224_2210.heic"), Uri.parse("content://com.example.cloud/plan.pdf")))
                }
            }
        }
        lateinit var choice: FileChoice
        screen.setContent { CompositionLocalProvider(LocalActivityResultRegistryOwner provides pages) { choice = rememberFileChoice(place, 2) } }
        screen.runOnIdle { choice.documents() }
        assertEquals(listOf("application/pdf", "text/*", "application/json", "application/xml", "image/*"), kinds)
        screen.waitUntil(5_000) { place.basket.files.size == 2 && place.basket.files.none { it.name.isEmpty() } }
        assertEquals(listOf("Photo 1.jpg" to FileKind.JPEG, "plan.pdf" to FileKind.OTHER), place.basket.files.map { it.name to it.kind })
    }

    /** Another app that has files. */
    class Cloud : ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: Uri) = if (uri.lastPathSegment!!.endsWith(".heic")) "image/heic" else "application/pdf"
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor =
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf(uri.lastPathSegment)) }
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
    }

    /** Two photos with one name had one "Remove" too. The number says nothing about when they were taken. */
    @Test fun eachPhotoHasANumberOfItsOwn() {
        val basket = FileBasket(null, { it }, 0)
        val photo = FileBasket.About("Photo.jpg", isPhoto = true)
        fun names() = basket.files.map { it.name }
        val first = basket.expect(listOf(photo, photo)).first()
        assertEquals(listOf("Photo 1.jpg", "Photo 2.jpg"), names())
        basket.leave(listOf(first))
        basket.expect(listOf(photo))
        assertEquals("the one that stays keeps its number, and the new one has none that was there", listOf("Photo 2.jpg", "Photo 3.jpg"), names())
        val (document, picture) = basket.expect(listOf(FileBasket.About("", isPhoto = false), FileBasket.About("", isPhoto = false)))
        basket.call(document, FileBasket.About("Photo 9.jpg", isPhoto = false))
        basket.call(picture, photo)
        assertEquals("a document keeps its own name, and a picture out of the files is counted like the others", listOf("Photo 2.jpg", "Photo 3.jpg", "Photo 9.jpg", "Photo 10.jpg"), names())
        basket.leave(basket.files.map { it.id })
        basket.expect(listOf(photo))
        assertEquals("the next words begin anew", listOf("Photo 1.jpg"), names())
    }

    @Test fun whatFailedCanGoAgainOrAway() {
        show(file("a.jpg", failed(PutResult.NoAnswer)))
        screen.onNodeWithContentDescription("Send a.jpg again").assertHasClickAction().performClick()
        screen.onNodeWithContentDescription("Remove a.jpg").performClick()
        assertEquals(listOf("again a.jpg", "away a.jpg"), pressed)
    }

    /** The line broke, or the answer was lost. Nobody knows here whether the computer has it, whole or in part. */
    @Test fun whatNobodyKnowsIsNotCalledHalf() {
        show(file("a.jpg", failed(PutResult.NoAnswer)))
        screen.onNodeWithText("It is not certain that this file has arrived. Try again.", useUnmergedTree = true).assertExists()
    }

    /** For the one it is enough to wait, for the other somebody has to make room at the computer. */
    @Test fun aBusyComputerAndAFullOneAreNotTheSame() {
        show(file("a.jpg", failed(PutResult.Busy)), file("b.jpg", failed(PutResult.NoRoom)))
        val said = listOf("a.jpg", "b.jpg").map { screen.onNodeWithText(it).fetchSemanticsNode().config[SemanticsProperties.Text].last().text }
        assertEquals(listOf("Another file is on its way. Try again in a moment.", "The computer has no room for it."), said)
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
