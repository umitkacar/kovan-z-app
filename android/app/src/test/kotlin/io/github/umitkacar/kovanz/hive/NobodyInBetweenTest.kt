package io.github.umitkacar.kovanz.hive

import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.LocalIsUnder
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Keep
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.link.Led
import io.github.umitkacar.kovanz.link.NoAnswer
import io.github.umitkacar.kovanz.link.There
import io.github.umitkacar.kovanz.talk.HerRoom
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRoom
import java.io.File
import java.time.Duration
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Somebody's page was left open on a computer, and the person comes back to that computer for somebody else. The page of before is not there for
 * a moment either: it would count as a visit, and nobody has seen it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h900dp")
class NobodyInBetweenTest {
    @get:Rule(order = 0) val folder = TemporaryFolder()
    @get:Rule(order = 1) val phone = createAndroidComposeRule<ComponentActivity>()
    private var reading by mutableStateOf(HiveReading())
    /** False: another computer is open. */
    private var isOpen by mutableStateOf(true)
    private var led by mutableStateOf<Led?>(null)
    private val said = WhatTheySaid()
    private val place = SaidPlace(said, { it }, {}, {}, {}, {}, { _, _ -> }, {}, LazyListState())
    private val round = Round()
    private val overAll = RoundOverAll()
    private val further = RoundFurther(overAll, HERE, { emptyList() }, { it }, { emptySet() }, { _, _ -> }, { true }) {}
    private val rooms = mutableMapOf<AgentId, HerRoom>()
    private fun memory() = TalkMemory(File(folder.root, "talk"))
    private fun room(agent: AgentId) = rooms.getOrPut(agent) {
        val ways = ComputerWays { throw NoAnswer(NoAnswer.Why.NOT_SENT) }
        HerRoom(TalkRoom(agent, ways, memory(), fileWay = ways, pauseMs = 1), ways, MainScope())
    }

    private fun agent(n: Int) = AgentId("p$n", "$n.1")
    private fun pane(n: Int, name: String, state: Pane.State) = Pane("%$n", name, "claude", state, null, state == Pane.State.DONE,
        Reach(agent(n), true, null, state == Pane.State.BLOCKED, null, emptyList(), pin = "p$n", doneMs = if (state == Pane.State.DONE) 100 else null))
    private fun reads(vararg panes: Pane) { reading = HiveReading(seen = reading.seen).read(listOf(Session("$0", "work", panes.toList())), 1, SystemClock.elapsedRealtime(), Inbox(emptyList(), emptyList(), true)) }
    private fun until(isSo: () -> Boolean) = phone.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); phone.waitForIdle(); isSo() }
    private fun isAt(name: String) = phone.onAllNodes(hasTestTag("title") and hasText(name, substring = true)).fetchSemanticsNodes().size == 1

    /** Ada's page stands open here. Then the person goes to another computer, and meanwhile she finishes. A message to her that never left lies in her note. */
    private fun leavesAdaOpen(eve: Pane.State) {
        reads(pane(1, "ada", Pane.State.IDLE), pane(2, "eve", Pane.State.IDLE))
        LookStore(phone.activity).look = Look.LIST
        phone.setContent { HiveTheme {
            val places = rememberSaveableStateHolder()
            if (isOpen) places.SaveableStateProvider(HERE) { CompositionLocalProvider(LocalIsUnder provides (overAll.leadsTo != null)) {
                ComputerHive(reading, HiveStory().read(reading.sessions, 0), null, HERE, ::room, {}, {}, sees = { panes -> reading = reading.copy(seen = reading.seen.with(panes, reading.sessions)) },
                    led = led, arrived = { led = null }, round = round, further = further, said = place)
            } }
        } }
        phone.waitForIdle()
        phone.onAllNodes(hasText("ada", substring = true) and hasClickAction()).onFirst().performClick()
        until { isAt("ada") }
        phone.runOnIdle { isOpen = false }
        phone.waitForIdle()
        assertEquals(0, phone.onAllNodesWithTag("title").fetchSemanticsNodes().size)
        phone.runOnIdle {
            rooms.clear()
            assertTrue(memory().save(TalkMemory.Note(outgoing = TalkMemory.Outgoing("to ada", keep = Keep("[x]", 0, talk = "r"), sentMs = 1)), TalkMemory.keyOf(agent(1))))
            reads(pane(1, "ada", Pane.State.DONE), pane(2, "eve", eve))
        }
        assertTrue("nobody has seen it, or this shows nothing", isNews())
    }
    private fun isNews() = reading.isUnseen(reading.sessions.single().panes.first())
    private fun nobodyWasAtAda() {
        assertTrue("her end is news as before", isNews())
        assertEquals("her words are not in a field that nobody has seen", "", rooms[agent(1)]?.talk?.draft.orEmpty())
        assertEquals("the Inbox finds them in the note", "to ada", memory().load(TalkMemory.keyOf(agent(1))).outgoing?.text)
    }

    @Test fun onTheWayFromWhatTheySaidNobodyElseIsVisited() {
        leavesAdaOpen(eve = Pane.State.IDLE)
        val way = WhatTheySaid.Way(HERE, WhatTheySaid.End(agent(2), 1))
        phone.runOnIdle { said.begin(listOf(HERE)); said.goes(way); isOpen = true }
        phone.waitForIdle()
        // Both in one step, as the app does it.
        phone.runOnIdle { led = Led(HERE, "$0", "%2", isFromSaid = true); said.hasGone(way) }
        until { led == null && isAt("eve") }
        nobodyWasAtAda()
    }

    @Test fun norInTheRoundOverAllComputers() {
        leavesAdaOpen(eve = Pane.State.BLOCKED)
        phone.runOnIdle {
            overAll.begin("attic")
            assertTrue(overAll.leave(HERE, Round(), HiveReading(), listOf(HERE to There.Some(1, true))))
            // Only what was read behind the change counts there.
            reads(pane(1, "ada", Pane.State.DONE), pane(2, "eve", Pane.State.BLOCKED))
            assertEquals("eve", overAll.goOn(round, reading)?.second?.name)
            isOpen = true
        }
        until { overAll.leadsTo == null && isAt("eve") }
        nobodyWasAtAda()
    }

    private companion object { const val HERE = "garden" }
}
