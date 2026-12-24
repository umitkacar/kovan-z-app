package io.github.umitkacar.kovanz.joy

import android.content.Context

/** The choice of the sounds on this phone. Nothing in it is secret, and it goes nowhere. */
class SoundStore(context: Context) {
    private val kept = context.applicationContext.getSharedPreferences("sounds", Context.MODE_PRIVATE)

    var choice: SoundChoice
        get() = SoundChoice(SoundSwitches(kept.getBoolean(SOUNDS, true), kept.getBoolean(SONG, true), kept.getBoolean(TOUCHES, true)), Song.of(kept.getString(PIECE, null)), SoundSet.of(kept.getString(SET, null)))
        set(value) = kept.edit().putBoolean(SOUNDS, value.switches.sounds).putBoolean(SONG, value.switches.song).putBoolean(TOUCHES, value.switches.touches)
            .putString(PIECE, value.song.key).putString(SET, value.set.key).apply()

    /** The dance for finished work. On until the person switches it off. */
    var dances: Boolean
        get() = kept.getBoolean(DANCE, true)
        set(value) = kept.edit().putBoolean(DANCE, value).apply()

    private companion object {
        const val SOUNDS = "calls"
        const val SONG = "music"
        const val TOUCHES = "touches"
        const val PIECE = "piece"
        const val SET = "set"
        const val DANCE = "dance"
    }
}
