package io.github.umitkacar.kovanz.joy

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.Pane

/**
 * What a touch on the page about the sounds does (SoundPage of the iPhone app). A touch chooses, and the person hears the choice
 * at once; there is nothing to save. [keep] writes the choice down, and [Sounds] must read it from there.
 */
class SoundChoosing(
    private val sounds: Sounds, first: SoundChoice, private val keep: (SoundChoice) -> Unit,
    /** Does something after so many milliseconds, on the main thread. */
    private val later: (Long, () -> Unit) -> Unit,
) {
    var choice by mutableStateOf(first); private set
    /** The piece that sounds now. */
    var heard by mutableStateOf<Song?>(null); private set
    private var turn = 0
    /** Each touch takes the next of the five pitches, so a person hears that agents differ. */
    var pitch by mutableStateOf(0); private set

    private fun choose(next: SoundChoice) { choice = next; keep(next) }

    fun music(isOn: Boolean) {
        choose(choice.copy(switches = choice.switches.copy(song = isOn)))
        if (isOn) hear(choice.song) else stop()
    }

    /** The piece that sounds is silent after a second touch; it stays the chosen one. */
    fun piece(song: Song) {
        if (song == heard) return stop()
        choose(choice.copy(song = song))
        hear(song)
    }

    fun calls(isOn: Boolean) {
        choose(choice.copy(switches = choice.switches.copy(sounds = isOn)))
        if (isOn) sounds.play(Tone.InSet.CALLS)
    }

    fun touches(isOn: Boolean) {
        choose(choice.copy(switches = choice.switches.copy(touches = isOn)))
        sounds.touch()
    }

    fun set(set: SoundSet) {
        stop()
        choose(choice.copy(set = set))
        sounds.hear(set)
    }

    fun voice(state: Pane.State) {
        sounds.demonstrate(Tone.Voice(state, "${pitch % BeeVoice.PITCHES}"))
        pitch++
    }

    /** Also when the page is left. */
    fun stop() {
        turn++
        heard = null
        sounds.stopHearing()
    }

    private fun hear(song: Song) {
        val mine = ++turn
        heard = song
        sounds.hear(song) { lengthMs -> later(lengthMs) { if (mine == turn) heard = null } }
    }
}
