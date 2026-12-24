package io.github.umitkacar.kovanz.settings

import io.github.umitkacar.kovanz.joy.Owner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {
    private var kept = Chosen()
    private val asked = mutableListOf<(Boolean) -> Unit>()
    private val owner = object : Owner {
        override val asksOnAPageOfItsOwn = false
        override fun ask(answer: (Boolean) -> Unit) { asked += answer }
    }
    private fun settings(first: Chosen = Chosen()) = Settings(first) { kept = it }

    @Test fun anybodyMayPutTheDoorThere() {
        settings().door(isWanted = true, owner)
        assertTrue(kept.hasDoor)
        assertEquals(0, asked.size)
    }

    /** Else whoever picks up an open phone would take the lock away for good. */
    @Test fun onlyTheOwnerTakesTheDoorAway() {
        kept = Chosen(hasDoor = true)
        val settings = settings(kept)
        settings.door(isWanted = false, owner)
        assertTrue("before the answer", settings.chosen.hasDoor)
        asked.last()(false)
        assertTrue("a no", settings.chosen.hasDoor && kept.hasDoor)
        settings.door(isWanted = false, owner)
        asked.last()(true)
        assertFalse(settings.chosen.hasDoor || kept.hasDoor)
    }

    /** The page was made anew under the first question, and its answer never comes. */
    @Test fun aLostQuestionDoesNotKillTheSwitch() {
        val settings = settings(Chosen(hasDoor = true))
        settings.door(isWanted = false, owner)
        settings.door(isWanted = false, owner)
        assertEquals(2, asked.size)
        asked.first()(true)
        assertTrue("the answer to an older question", settings.chosen.hasDoor)
        asked.last()(true)
        assertFalse(settings.chosen.hasDoor)
    }

    @Test fun whoPutsTheDoorBackIsNotOverruledByAnOldAnswer() {
        val settings = settings(Chosen(hasDoor = true))
        settings.door(isWanted = false, owner)
        settings.door(isWanted = true, owner)
        asked.last()(true)
        assertTrue(settings.chosen.hasDoor && kept.hasDoor)
    }

    @Test fun whoSwitchesTheDanceOnSeesItOnce() {
        var seen = 0
        val settings = settings()
        settings.dance(false) { seen++ }
        assertEquals(false to 0, kept.dances to seen)
        settings.dance(true) { seen++ }
        assertEquals(true to 1, kept.dances to seen)
    }

    @Test fun aChoiceLeavesTheOthersAsTheyAre() {
        val settings = settings(Chosen(hasDoor = true, dances = false))
        settings.appearance(Appearance.NIGHT)
        assertEquals(Chosen(hasDoor = true, dances = false, appearance = Appearance.NIGHT), kept)
    }

    @Test fun whatIsNotKnownIsThePhones() {
        assertEquals(Appearance.PHONE, Appearance.of("sepia"))
        for (one in Appearance.entries) assertEquals(one, Appearance.of(one.key))
    }
}
