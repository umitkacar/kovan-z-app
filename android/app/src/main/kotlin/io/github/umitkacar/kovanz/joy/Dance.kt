package io.github.umitkacar.kovanz.joy

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.hive.HiveStory

/**
 * An agent has finished: the bees dance around their queen, under fireworks (Dance of the iPhone app). While the film lies over the
 * page, a touch ends it and reaches nothing under it; and when an agent begins to wait, it is gone in the same moment as the question
 * appears. One for the whole process, on the main thread.
 */
class Dance(
    private val sounds: Sounds,
    /** The switch in Settings. */
    private val isOn: () -> Boolean,
    /** Not for a person who wants no movement, and not while the battery is saved. */
    private val mayMove: () -> Boolean,
    private val nowMs: () -> Long,
) {
    /** [who]: the names as the computer gave them; the page cleans them. Empty when a person only wants to see the dance. */
    data class Show(val id: Int, val who: List<String>)

    var show by mutableStateOf<Show?>(null); private set
    /** The person types. Then nothing lies over the page. */
    var isTyping by mutableStateOf(false)
    val isBusy get() = isTyping || sounds.isReading

    private val rule = DanceRule()
    private val buzz = BuzzRule()
    private var count = 0

    /** What the hive says after a reading. Behind a closed door, or during the opening, nobody calls this. */
    fun hears(before: HiveStory, now: HiveStory) {
        val waiting = now.tally.waiting
        val beat = now.beat
        if (beat != null && beat != before.beat) {
            if (begins(beat, waiting)) return
            val needsYou = beat.kind == HiveStory.Beat.Kind.NEEDS_YOU
            // The hive calls, and the bee who asks is heard in it. Finished work has her glad voice.
            if (needsYou) sounds.play(Tone.InSet.CALLS)
            beat.pane?.let { sounds.play(Tone.Voice(if (needsYou) Pane.State.BLOCKED else Pane.State.DONE, it)) }
        }
        // No news, only life in the hive: a soft buzz when somebody takes off, comes home or is gone.
        val turn = now.turn
        if (turn != null && turn != before.turn && show == null && !isBusy && buzz.sounds(nowMs())) sounds.play(Tone.Voice(turn.state, turn.pane))
    }

    /** True when the bees dance for this beat; then the dance has the sound too. */
    private fun begins(beat: HiveStory.Beat, waiting: Int): Boolean {
        val isFinished = beat.kind == HiveStory.Beat.Kind.HONEY
        if (!isOn() || !mayMove() || !rule.starts(isFinished, waiting, isBusy, nowMs())) return false
        show = Show(++count, beat.who)
        return true
    }

    /** To see it once, from Settings. */
    fun rehearse() { if (mayMove()) show = Show(++count, emptyList()) }

    /** The first picture of the film is there: the sound starts with it. */
    fun isSeen(id: Int) { if (show?.id == id) sounds.play(Tone.Common.DANCE) }

    /** An older film that ends late does not end the next one. */
    fun ends(id: Int) { if (show?.id == id) show = null }

    /** Before its end: a touch, a question, the first letter, or the app is left. At once, and the sound goes too. */
    fun breaksOff() {
        if (show == null) return
        sounds.leave(Tone.Common.DANCE)
        show = null
    }
}
