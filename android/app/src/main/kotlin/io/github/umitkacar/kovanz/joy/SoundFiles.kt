package io.github.umitkacar.kovanz.joy

import io.github.umitkacar.kovanz.contract.Pane

/**
 * A piece of music for the opening (Song of the iPhone app). It has no words; the bees in it call in the language on the
 * screen. The order is the one of the page: from slow to lively.
 */
enum class Song(val key: String, val pace: Pace) {
    EVENING("evening", Pace.SLOW), HONEY("honey", Pace.SLOW), WALK("walk", Pace.SLOW),
    MEADOW("meadow", Pace.MEDIUM), COMB("comb", Pace.MEDIUM), SUNRISE("sunrise", Pace.MEDIUM),
    FEAST("feast", Pace.LIVELY);

    enum class Pace { SLOW, MEDIUM, LIVELY }

    /** [language]: of the texts on the screen, not of the phone. */
    fun file(language: String) = "song-$key-${if (language == "tr") "tr" else "en"}"

    companion object {
        /** What plays until the person chooses another one. */
        val FIRST = EVENING
        fun of(key: String?) = entries.find { it.key == key } ?: FIRST
    }
}

/** The instrument of the short sounds: touches, calls and answers. Their notes and their meaning are the same in every set. */
enum class SoundSet(val key: String) {
    WINGS("wings"), WOOD("wood"), DROP("drop"), BELL("bell"), FELT("felt");

    companion object { fun of(key: String?) = entries.find { it.key == key } ?: WINGS }
}

/** Every short sound of the app, by its meaning. */
sealed interface Tone {
    fun file(set: SoundSet): String

    /** These are in every set. */
    enum class InSet(val key: String) : Tone {
        TAP("tap"), BACK("back"), KEY("key"), ENTER("enter"), CALLS("calls"), HONEY("honey"), SENT("sent"), FAILED("failed");
        override fun file(set: SoundSet) = "${set.key}-$key"
    }

    /** These are the same in every set. */
    enum class Common(val key: String) : Tone {
        OPENING("opening"), DANCE("dance");
        override fun file(set: SoundSet) = key
    }

    /** What a bee says: how she is, in the pitch of her own. */
    data class Voice(val state: Pane.State, val agent: String) : Tone {
        override fun file(set: SoundSet) = BeeVoice.name(state, agent)
    }
}
