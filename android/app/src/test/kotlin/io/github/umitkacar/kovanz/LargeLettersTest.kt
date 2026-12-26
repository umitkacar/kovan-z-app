package io.github.umitkacar.kovanz

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.link.ComputerLine
import io.github.umitkacar.kovanz.link.ComputerTitle
import io.github.umitkacar.kovanz.link.LocalComputerName
import io.github.umitkacar.kovanz.tasks.ProjectRow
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
}
