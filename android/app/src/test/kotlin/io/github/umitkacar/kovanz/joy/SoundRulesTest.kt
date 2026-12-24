package io.github.umitkacar.kovanz.joy

import io.github.umitkacar.kovanz.joy.SoundRules.Opening
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundRulesTest {
    private val here = Surroundings(isInFront = true, isRingerOn = true)
    private val all = SoundSwitches()

    @Test fun eachSwitchTakesItsOwnSoundsAway() {
        assertTrue(SoundRules.mayPlay(here, all) && SoundRules.mayTouch(here, all))
        assertFalse(SoundRules.mayPlay(here, all.copy(sounds = false)))
        assertTrue(SoundRules.mayTouch(here, all.copy(sounds = false)))
        assertFalse(SoundRules.mayTouch(here, all.copy(touches = false)))
        assertTrue(SoundRules.mayPlay(here, all.copy(touches = false, song = false)))
    }

    @Test fun nothingIsHeardWhereNobodyWantsIt() {
        for (now in listOf(here.copy(isRingerOn = false), here.copy(isInFront = false), here.copy(isReading = true))) {
            assertFalse(now.toString(), SoundRules.mayPlay(now, all) || SoundRules.mayTouch(now, all) || SoundRules.mayDemonstrate(now))
        }
    }

    @Test fun whoAsksToHearAVoiceHearsItWhateverTheSwitchesSay() = assertTrue(SoundRules.mayDemonstrate(here))

    /** The iPhone's opening stayed silent because it asked whether the app was in front, once, before it was. */
    @Test fun theOpeningIsHeardBeforeTheAppCountsAsInFront() = assertEquals(Opening.SONG, SoundRules.opening(here.copy(isInFront = false), all))

    @Test fun whatTheOpeningBeginsWith() {
        assertEquals(Opening.SONG, SoundRules.opening(here, all.copy(sounds = false)))
        assertEquals(Opening.SCENE, SoundRules.opening(here, all.copy(song = false)))
        assertEquals(Opening.NOTHING, SoundRules.opening(here, all.copy(song = false, sounds = false)))
        assertEquals("the person's own music comes first", Opening.NOTHING, SoundRules.opening(here.copy(hasOtherMusic = true), all))
        assertEquals(Opening.NOTHING, SoundRules.opening(here.copy(isRingerOn = false), all))
    }

    @Test fun aCallAndTheDanceEndTheSong() {
        assertEquals(listOf(Tone.InSet.CALLS), Tone.InSet.entries.filter(SoundRules::endsTheSong))
        assertEquals(listOf(Tone.Common.DANCE), Tone.Common.entries.filter(SoundRules::endsTheSong))
    }
}
