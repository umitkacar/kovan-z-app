package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.Work
import java.util.UUID

/**
 * What she has said to one message. It comes back in her talk with its own id, and whatever she says behind it, up to the next thing
 * that a person typed, belongs to it. Nothing is guessed out of times.
 *
 * The talk does not say where a turn of hers ends, nor that a person has stopped her: whoever was stopped in the middle rests as well,
 * and half a sentence counts as [State.ANSWERED].
 */
data class AnswerTo(
    val state: State,
    /** The item of the message, to go to it in the talk. Null: [State.NOT_THERE]. */ val message: String? = null,
    /** All her words to it, oldest first. The last ones are her answer, those before them stood between her steps. */ val words: List<TalkItem> = emptyList(),
    /** She said nothing before the next message came, so these are her words to both. */ val isShared: Boolean = false,
) {
    enum class State {
        /** Not in what was read of the talk. That says nothing about the message. */
        NOT_THERE,
        /** No word yet, and nobody knows that she works. */
        NOT_YET,
        /** And has said nothing so far. */
        AT_WORK,
        /** She has said something and works on. */
        SO_FAR,
        /** She has said something, and nobody knows whether that was all. */
        PERHAPS_MORE,
        /** Her turn is over. That is not: she has done it. */
        ANSWERED,
        /** Her turn is over, but the next message came before her words. They may belong to that one alone. */
        SHARED,
        /** Her turn is over, and there was work and no word. */
        WITHOUT_WORDS,
        /** A question stands on her screen. */
        ASKS,
        /** Her turn ended in an error. The words of the error can stand among hers. */
        FAILED,
        /** A person typed something behind her words. That can have come into the middle of her turn, so nobody knows whether they were all. */
        WENT_ON,
    }

    /** Nobody sees her any more: she has gone, or the computer is silent. What was still to come is not known, and what was over stays so. */
    fun unseen(): AnswerTo = when (state) {
        State.NOT_YET, State.AT_WORK, State.SO_FAR, State.PERHAPS_MORE, State.ASKS -> (if (words.isEmpty()) State.NOT_YET else State.PERHAPS_MORE).let { if (it == state) this else copy(state = it) }
        State.NOT_THERE, State.ANSWERED, State.SHARED, State.WITHOUT_WORDS, State.FAILED, State.WENT_ON -> this
    }

    companion object {
        /**
         * [items], [doing]: her talk, read after [pane]. [said]: the id of the message.
         * [seenMs]: when the computer looked at [pane], by its own clock, as the times of the items are. Null: not known, and nobody rests for certain.
         */
        fun of(items: List<TalkItem>, doing: Work?, said: UUID, pane: Pane, seenMs: Long?): AnswerTo {
            val place = items.indexOfFirst { it.said == said }
            if (place < 0) return AnswerTo(State.NOT_THERE)
            var rest = items.drop(place + 1)
            var isShared = false
            while (true) {
                val next = rest.indexOfFirst { it.who == TalkItem.Who.ME }
                val stretch = if (next < 0) rest else rest.take(next)
                val words = stretch.filter { !it.text.isNullOrBlank() }
                val state = when {
                    next < 0 -> atTheEnd(words.isNotEmpty(), stretch.any { it.work != null }, doing, pane, seenMs != null && seenMs >= items.maxOf { it.atMs })
                    words.isNotEmpty() -> State.WENT_ON
                    else -> { rest = rest.drop(next + 1); isShared = true; null }
                }
                if (state != null) return AnswerTo(if (isShared && state == State.ANSWERED) State.SHARED else state, items[place].id, words, isShared)
            }
        }

        /** An older look at her can still say that she rests, though she has begun since then. */
        private fun atTheEnd(hasWords: Boolean, hasWork: Boolean, doing: Work?, pane: Pane, isOfNow: Boolean): State {
            val works = doing != null || pane.reach?.turn != null || pane.state == Pane.State.WORKING
            val rests = isOfNow && !works && (pane.state == Pane.State.IDLE || pane.state == Pane.State.DONE || pane.holdsDraft)
            return when {
                pane.state == Pane.State.BLOCKED -> State.ASKS
                pane.hasFailed && isOfNow && doing == null -> State.FAILED
                hasWords -> if (rests) State.ANSWERED else if (works) State.SO_FAR else State.PERHAPS_MORE
                works -> State.AT_WORK
                rests && hasWork -> State.WITHOUT_WORDS
                else -> State.NOT_YET
            }
        }
    }
}
