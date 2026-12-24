package io.github.umitkacar.kovanz.joy

import io.github.umitkacar.kovanz.contract.Pane

/**
 * How a worker sounds (BeeVoice of the iPhone app): her state decides what she says, and her agent in which of five pitches. So
 * a person learns six voices, and still knows one bee from another.
 */
object BeeVoice {
    const val PITCHES = 5

    /** Every voice there is, each state in every pitch. The numbers of the signs 0 to 4 follow each other, so these five agents have five pitches. */
    val all: List<Tone.Voice> get() = Pane.State.entries.flatMap { state -> (0 until PITCHES).map { Tone.Voice(state, "$it") } }.distinctBy { it.file(SoundSet.WINGS) }

    /** The name of the sound: "working1" to "done5", and one each for a bee that is gone or cannot be read. */
    fun name(state: Pane.State, agent: String): String = name(state, agent.toByteArray().sumOf { it.toInt() and 0xff })

    fun name(state: Pane.State, pitch: Int): String {
        val word = when (state) {
            Pane.State.WORKING -> "working"
            Pane.State.IDLE -> "idle"
            Pane.State.BLOCKED -> "blocked"
            Pane.State.DONE -> "done"
            Pane.State.DOWN -> return "down"
            Pane.State.UNKNOWN -> return "unknown"
        }
        return word + (pitch % PITCHES + 1)
    }
}
