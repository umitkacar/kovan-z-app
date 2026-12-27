package io.github.umitkacar.kovanz

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.TalkFile
import io.github.umitkacar.kovanz.link.ComputerLine
import io.github.umitkacar.kovanz.link.ComputerTitle
import io.github.umitkacar.kovanz.link.LocalComputerName
import io.github.umitkacar.kovanz.talk.FileBasket.Attachment
import io.github.umitkacar.kovanz.talk.FileTray
import io.github.umitkacar.kovanz.talk.FilesOf
import io.github.umitkacar.kovanz.talk.PutResult
import io.github.umitkacar.kovanz.tasks.ProjectRow
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Two computers and two folders whose names differ only in the middle or at the end are told apart also by whoever needs the largest letters. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f)
class LargeLettersTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private val name = "workstation-in-the-cellar-2"

    @Test fun theNameOfAComputerIsWhole() {
        phone.setContent { HiveTheme { CompositionLocalProvider(LocalComputerName provides name) { Column(Modifier.padding(16.dp)) { ComputerLine(); Box { ComputerTitle("$name-b", false) {} } } } } }
        phone.isWhole("Computer: $name", lines = 5)
        phone.isWhole("$name-b", lines = 4)
    }

    @Test fun thePlaceOfAProjectIsWhole() {
        val place = "~/work/web/shop/release-notes-2"
        phone.setContent { HiveTheme { ProjectRow(Project("p", "notes", place, 1, null, null), isChosen = true, isOn = true) {} } }
        phone.isWhole(place, lines = 4)
    }

    /** What ends before its end can be any kind of file, and any of several. */
    private fun theNameOfAFileKeepsItsEnd(lines: Int = 6, what: @Composable (String) -> Unit) {
        var file by mutableStateOf("garden-plan-2.pdf")
        phone.setContent { HiveTheme { what(file) } }
        phone.isWhole(file, lines)
        val long = "a report about everything that has happened in the hive since ".repeat(3) + "monday-part-2.pdf"
        phone.runOnIdle { file = long }
        phone.waitForIdle()
        val shown = phone.onNodeWithText("…y-part-2.pdf", substring = true, useUnmergedTree = true).fetchSemanticsNode().config
        phone.isWhole(shown[SemanticsProperties.Text].single().text, lines)
        assertEquals("the ear gets all of it", listOf(long), shown[SemanticsProperties.ContentDescription])
    }

    /** Between its sign and two buttons there is the least room, and below it stand the notes and the field of a talk. */
    @Test fun theNameOfAFileThatGoesAlongKeepsItsEnd() = theNameOfAFileKeepsItsEnd(lines = 3) {
        FileTray(listOf(Attachment(UUID(0, 1), it, FileKind.PDF, Attachment.State.Failed(PutResult.NoAnswer))), null, { true }, {}, {})
    }

    @Test fun theNameOfAFileThatWentKeepsItsEnd() = theNameOfAFileKeepsItsEnd { Box(Modifier.padding(16.dp)) { FilesOf(listOf(TalkFile(it, FileKind.PDF))) } }

    /** The word stands below the name. Beside it there would be no room for either. */
    @Test fun theNameOfAFileThatIsGoneKeepsItsEnd() {
        theNameOfAFileKeepsItsEnd { Box(Modifier.padding(16.dp)) { FilesOf(listOf(TalkFile(it, FileKind.GONE))) } }
        phone.breaksOnlyBetweenWords("Not there any more", lines = 3)
    }

    /** 1 in a Config of a test means that it says nothing, and the 2 of the class would stay. */
    @Test fun inUsualLettersItHasOneLine() {
        val long = "everything-that-has-happened-in-the-hive-since-monday-part-2.pdf"
        phone.setContent { HiveTheme { CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1f)) { Column { FileTray(listOf(Attachment(UUID(0, 1), long, FileKind.PDF, Attachment.State.There)), null, { true }, {}, {}); FilesOf(listOf(TalkFile("b-$long", FileKind.PDF))) } } } }
        for (name in listOf(long, "b-$long")) assertEquals(name, 1, phone.layoutOf(phone.onNodeWithText(name, useUnmergedTree = true)).lineCount)
    }
}
