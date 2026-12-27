package io.github.umitkacar.kovanz

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.github.umitkacar.kovanz.agents.Beginning
import io.github.umitkacar.kovanz.agents.NewAgentPage
import io.github.umitkacar.kovanz.board.BoardPage
import io.github.umitkacar.kovanz.board.BoardRoom
import io.github.umitkacar.kovanz.changes.ChangesPage
import io.github.umitkacar.kovanz.changes.ChangesRoom
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.happened.HappenedPage
import io.github.umitkacar.kovanz.happened.HappenedRoom
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.share.SharePage
import io.github.umitkacar.kovanz.share.Shared
import io.github.umitkacar.kovanz.tasks.TaskRoom
import io.github.umitkacar.kovanz.tasks.TasksPage
import java.io.File
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A wheel that turns says that something is awaited and not what. Whoever cannot see it was told nothing at all. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w400dp-h800dp")
class WaitingTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    /** A computer that takes its time for each answer. */
    private val slow = ComputerWays { awaitCancellation() }
    private val reading = HiveReading()
    private val agent = AgentId("1.2.3", "70.99")

    @Test fun eachPageSaysWhatItWaitsFor() {
        val happened = HappenedRoom(slow, null, {})
        val board = BoardRoom(slow)
        val beginning = Beginning(slow)
        val tasks = TaskRoom(slow)
        val pages = listOf<Pair<String, @Composable () -> Unit>>(
            "Reading what happened" to { HappenedPage(happened, reading, null, { _, _ -> }, {}) {} },
            "Reading the list" to { BoardPage(board, reading) {} },
            "Reading the changes" to { ChangesPage(agent, {}) { ChangesRoom(agent, slow) } },
            "Reading the projects" to { NewAgentPage(beginning, rememberCoroutineScope(), reading, null, {}, { _, _ -> }, {}, null) },
            "Reading the tasks" to { TasksPage(tasks, reading, true, null, {}, { _, _, _ -> }) {} },
            "Connecting" to { SharePage(Shared("words"), "computer 1", reading, null, {}, { _, _, _ -> }, {}) },
        )
        var at by mutableIntStateOf(0)
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { key(at) { pages[at].second() } } } }
        for ((i, page) in pages.withIndex()) {
            phone.runOnIdle { at = i }
            phone.waitForIdle()
            val said = phone.onNodeWithText(page.first).assertExists("${page.first} is not said").fetchSemanticsNode()
            assertEquals("${page.first}: also to whoever hears the page", LiveRegionMode.Polite, said.config.getOrNull(SemanticsProperties.LiveRegion))
            assertEquals("${page.first}: the wheel says nothing more", 0, wheels())
        }
    }
    private fun wheels() = phone.onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate), useUnmergedTree = true).fetchSemanticsNodes().size

    /** In these files the words stand beside the wheel, or the row in which it turns has them. Any other page takes [Waiting]. */
    @Test fun noOtherWheelTurnsWithoutAWord() {
        val sources = File(System.getProperty("kovanz.main")!!, "kotlin").walk().filter { it.extension == "kt" }.toList()
        assertTrue("the sources were read", sources.size > 50)
        val known = setOf("CheckPage.kt", "EndCard.kt", "FileTray.kt", "GivenViews.kt", "IntroducePage.kt", "PairScreen.kt", "QuestionCard.kt", "SearchPage.kt", "StopLine.kt", "TerminalPage.kt", "Waiting.kt", "WhatTheySaidPage.kt")
        assertEquals(known, sources.filter { "CircularProgressIndicator(" in it.readText() }.map { it.name }.toSet())
    }
}
