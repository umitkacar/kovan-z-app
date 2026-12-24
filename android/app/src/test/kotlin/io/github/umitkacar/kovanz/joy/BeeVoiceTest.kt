package io.github.umitkacar.kovanz.joy

import io.github.umitkacar.kovanz.contract.Pane.State
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** As BeeVoiceTests of the iPhone app at 38a59a30, and against the files that both apps play. */
class BeeVoiceTest {
    private val all = State.entries.flatMap { state -> (0 until BeeVoice.PITCHES).map { BeeVoice.name(state, it) } }.toSet()

    @Test fun theStateDecidesWhatSheSaysAndTheAgentHowHigh() {
        val own = BeeVoice.name(State.WORKING, "%7").last()
        for ((state, word) in listOf(State.IDLE to "idle", State.BLOCKED to "blocked", State.DONE to "done")) {
            assertEquals("the same pitch in every state", word + own, BeeVoice.name(state, "%7"))
        }
        assertEquals(BeeVoice.PITCHES, (0 until 10).map { BeeVoice.name(State.WORKING, "%$it") }.toSet().size)
        assertEquals("down", BeeVoice.name(State.DOWN, "%7"))
        assertEquals("unknown", BeeVoice.name(State.UNKNOWN, "%7"))
        assertEquals(22, all.size)
    }

    /** A bee has the same voice on both phones: "%7" is 0x25 + 0x37 = 92, so the third pitch. A letter of two bytes counts as two. */
    @Test fun sheSoundsAsOnTheIPhone() {
        assertEquals("working3", BeeVoice.name(State.WORKING, "%7"))
        assertEquals("done${(0xc5 + 0x9f) % 5 + 1}", BeeVoice.name(State.DONE, "ş"))
    }

    @Test fun everyVoiceHasItsFile() {
        val files = File(System.getProperty("kovanz.sounds")!!).list()!!.toSet()
        assertTrue((all.map { "$it.m4a" } - files).toString(), files.containsAll(all.map { "$it.m4a" }))
    }
}
