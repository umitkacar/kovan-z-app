package io.github.umitkacar.kovanz.joy

import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.hive.HiveStory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** When the film lies over the page and when it goes, and what is heard instead of it. */
class DanceTest {
    private val heard = mutableListOf<String>()
    private var now = 1_000_000L
    private var isOn = true
    private var mayMove = true
    private val speaker = object : Speaker {
        override fun load(files: Collection<String>, then: () -> Unit) = then()
        override fun start(file: String, atMs: Long) = true.also { heard += file }
        override fun fade(file: String, overMs: Long) { heard += "$file out" }
        override fun lengthMs(file: String) = 0L
    }
    private val sounds = Sounds(speaker, { Surroundings(isInFront = true, isRingerOn = true) }, { SoundChoice() }, { "en" }, { now }, { _, act -> act() })
    private val dance = Dance(sounds, { isOn }, { mayMove }, { now })
    private var story = HiveStory()

    /** The next reading: a state for each agent, called a, b, c. */
    private fun reads(vararg states: Pane.State): Unit = reads(states.map { it to null })
    /** With the reason beside each state. */
    private fun reads(states: List<Pair<Pane.State, String?>>) {
        now += 3_000
        val panes = states.mapIndexed { i, (state, detail) -> Pane("%$i", "${'a' + i}", "claude", state, detail, false, null) }
        val next = story.read(listOf(Session("$1", "main", panes)), now)
        dance.hears(story, next)
        story = next
    }
    private fun voice(state: Pane.State, pane: String) = BeeVoice.name(state, pane)

    @Test fun finishedWorkIsDancedForAndTheSoundComesWithTheFirstPicture() {
        reads(Pane.State.WORKING, Pane.State.WORKING)
        reads(Pane.State.DONE, Pane.State.DONE)
        assertEquals(listOf("a", "b"), dance.show?.who)
        assertEquals(emptyList<String>(), heard)
        dance.isSeen(dance.show!!.id)
        assertEquals(listOf("dance"), heard)
        dance.ends(dance.show!!.id)
        assertNull(dance.show)
    }

    @Test fun whoFinishesSoonAfterHasHerVoiceOnly() {
        reads(Pane.State.WORKING, Pane.State.WORKING)
        reads(Pane.State.DONE, Pane.State.WORKING)
        dance.ends(dance.show!!.id)
        reads(Pane.State.DONE, Pane.State.DONE)
        assertNull(dance.show)
        assertEquals(listOf(voice(Pane.State.DONE, "%1")), heard)
    }

    @Test fun aCallIsHeardAndNotDanced() {
        reads(Pane.State.WORKING)
        reads(Pane.State.BLOCKED)
        assertNull(dance.show)
        assertEquals(listOf("wings-calls", voice(Pane.State.BLOCKED, "%0")), heard)
        reads(Pane.State.BLOCKED)
        assertEquals("one call for one question", 2, heard.size)
    }

    /** She stands still until a person goes on with her. The dance is for finished work alone. */
    @Test fun aFailedTurnIsOneCallAndNoDance() {
        val failed = Pane.State.UNKNOWN to "last_turn_failed"
        val call = listOf("wings-calls", voice(Pane.State.BLOCKED, "%0"))
        reads(Pane.State.WORKING)
        reads(listOf(failed))
        assertNull(dance.show)
        assertEquals(call, heard)
        reads(listOf(failed))
        assertEquals("one call for one failure", call, heard)
        reads(Pane.State.WORKING)
        heard.clear()
        reads(Pane.State.BLOCKED)
        reads(listOf(failed))
        assertEquals("from her question to a failure there is no second one", call, heard)
        assertNull(dance.show)
    }

    @Test fun nothingLiesOverAQuestionOrOverThePersonsWork() {
        reads(Pane.State.WORKING, Pane.State.BLOCKED)
        reads(Pane.State.DONE, Pane.State.BLOCKED)
        assertNull("somebody waits", dance.show)
        story = HiveStory()
        dance.isTyping = true
        reads(Pane.State.WORKING)
        reads(Pane.State.DONE)
        assertNull("the person types", dance.show)
        dance.isTyping = false
        sounds.isReading = true
        story = HiveStory()
        reads(Pane.State.WORKING)
        reads(Pane.State.DONE)
        assertNull("an answer is read aloud", dance.show)
    }

    @Test fun aTouchEndsItWithItsSound() {
        dance.rehearse()
        dance.isSeen(dance.show!!.id)
        dance.breaksOff()
        assertNull(dance.show)
        assertEquals(listOf("dance", "dance out"), heard)
        dance.breaksOff()
        assertEquals("there is nothing to end", 2, heard.size)
    }

    /** A film that was broken off may still say that it begins or ends. */
    @Test fun anOlderFilmDoesNotTouchTheNextOne() {
        dance.rehearse()
        val old = dance.show!!.id
        dance.breaksOff()
        dance.rehearse()
        heard.clear()
        dance.isSeen(old)
        dance.ends(old)
        assertEquals(emptyList<String>(), heard)
        assertEquals(old + 1, dance.show?.id)
    }

    @Test fun whoWantsNoFilmStillHearsTheNews() {
        isOn = false
        reads(Pane.State.WORKING)
        reads(Pane.State.DONE)
        assertNull(dance.show)
        assertEquals(listOf(voice(Pane.State.DONE, "%0")), heard)
        mayMove = false
        dance.rehearse()
        assertNull("no movement at all", dance.show)
    }

    @Test fun lifeInTheHiveIsASoftBuzzAndNotUnderAFilm() {
        reads(Pane.State.IDLE)
        reads(Pane.State.WORKING)
        assertEquals(listOf(voice(Pane.State.WORKING, "%0")), heard)
        reads(Pane.State.IDLE)
        assertEquals("a hive with many agents always moves", 1, heard.size)
        now += 10_000
        story = HiveStory()
        reads(Pane.State.IDLE)
        dance.rehearse()
        reads(Pane.State.WORKING)
        assertEquals(1, heard.size)
    }
}
