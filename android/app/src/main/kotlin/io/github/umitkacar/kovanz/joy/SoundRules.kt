package io.github.umitkacar.kovanz.joy

/** The three switches in Settings. On until the person switches them off. */
data class SoundSwitches(val sounds: Boolean = true, val song: Boolean = true, val touches: Boolean = true)

/** How the phone is at the moment in which something would be heard. */
data class Surroundings(
    /** The app is the one in front. A question for the owner or the shade over it does not count as away. */
    val isInFront: Boolean,
    /** The ringer is on. With "vibrate" and "silent" the app is silent, as the iPhone's with its silent switch. */
    val isRingerOn: Boolean,
    /** The person listens to something of another app. */
    val hasOtherMusic: Boolean = false,
    /** An answer is read aloud: nothing talks over it. */
    val isReading: Boolean = false,
)

/**
 * What may be heard when (the conditions of Sounds in the iPhone app). It plays nothing itself.
 */
object SoundRules {
    private fun canHear(now: Surroundings) = now.isRingerOn && !now.isReading

    /** A call, honey, an answer that went or did not, and the voice of a change. */
    fun mayPlay(now: Surroundings, switches: SoundSwitches) = switches.sounds && canHear(now) && now.isInFront

    /** A finger on a button, a key or a bee. */
    fun mayTouch(now: Surroundings, switches: SoundSwitches) = switches.touches && canHear(now) && now.isInFront

    /** The page about the voices and the choice of a set: the person asks to hear this one, whatever the switches say. */
    fun mayDemonstrate(now: Surroundings) = canHear(now) && now.isInFront

    enum class Opening { SONG, SCENE, NOTHING }

    /**
     * What the opening begins with. Its first picture stands before the app counts as in front, so this one does not ask for it:
     * the sound would never come. The person's own music comes first. Without the song the scene has its own short sound.
     */
    fun opening(now: Surroundings, switches: SoundSwitches): Opening = when {
        !canHear(now) || now.hasOtherMusic -> Opening.NOTHING
        switches.song -> Opening.SONG
        switches.sounds -> Opening.SCENE
        else -> Opening.NOTHING
    }

    /** One music at a time, and a call is always heard: these two end the song. */
    fun endsTheSong(tone: Tone) = tone == Tone.InSet.CALLS || tone == Tone.Common.DANCE
}
