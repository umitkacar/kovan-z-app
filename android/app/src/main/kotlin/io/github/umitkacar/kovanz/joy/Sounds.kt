package io.github.umitkacar.kovanz.joy

import io.github.umitkacar.kovanz.contract.Pane

/** What plays the files. The one of the phone is PhoneSpeaker. All calls come from the main thread. */
interface Speaker {
    /** Reads what is not read yet, away from the main thread. [then] comes on the main thread, also when a file could not be read. */
    fun load(files: Collection<String>, then: () -> Unit)
    /** At full strength, from [atMs] on. False when the file is not read yet. */
    fun start(file: String, atMs: Long = 0): Boolean
    /** Goes out softly, or at once with 0. [start] afterwards begins at full strength again. */
    fun fade(file: String, overMs: Long)
    fun lengthMs(file: String): Long
}

/** What the person chose on the page about the sounds. */
data class SoundChoice(val switches: SoundSwitches = SoundSwitches(), val song: Song = Song.FIRST, val set: SoundSet = SoundSet.WINGS)

/**
 * The voice of the hive (Sounds of the iPhone app): a song, one motif in many short sounds, and the wings of the bees. They are
 * silent with the ringer and lie over music without stopping it. Nothing waits for them.
 *
 * One for the whole process: when the phone is turned the page is made anew, and the opening must not be heard again.
 */
class Sounds(
    private val speaker: Speaker,
    /** [Surroundings.isReading] is filled in here. */
    private val surroundings: () -> Surroundings,
    private val choice: () -> SoundChoice,
    /** Of the texts on the screen. */
    private val language: () -> String,
    private val nowMs: () -> Long,
    /** Does something after so many milliseconds, on the main thread. */
    private val later: (Long, () -> Unit) -> Unit,
) {
    /** An answer is read aloud: nothing talks over it. */
    var isReading = false
        set(value) { field = value; if (value) endSong() }

    private var hasOpened = false
    /** Grows with every piece or set the person asks to hear: only the last one is played. */
    private var asked = 0
    private var song: String? = null

    private val now get() = surroundings().copy(isReading = isReading)
    private val switches get() = choice().switches
    private fun file(tone: Tone) = tone.file(choice().set)

    /** A call, honey, an answer that went or did not. */
    fun play(tone: Tone) {
        if (!SoundRules.mayPlay(now, switches)) return
        val file = file(tone)
        speaker.load(listOf(file)) {
            // Reading took a moment. The person may have left, or an answer is read aloud now.
            if (!SoundRules.mayPlay(now, switches)) return@load
            if (SoundRules.endsTheSong(tone)) endSong()
            speaker.start(file)
        }
    }

    /**
     * The opening scene does not wait: when the phone needs a moment to read, the sound begins where the scene is. The scene may
     * call again, until it was heard. The song begins with it and goes on in the hive.
     */
    fun open(sinceMs: Long, isEarly: () -> Boolean) {
        val what = SoundRules.opening(now, switches)
        val file = when (what) {
            SoundRules.Opening.SONG -> choice().song.file(language())
            SoundRules.Opening.SCENE -> file(Tone.Common.OPENING)
            SoundRules.Opening.NOTHING -> return prepare()
        }
        speaker.load(listOf(file)) {
            if (!hasOpened && isEarly() && SoundRules.opening(now, switches) == what && speaker.start(file, maxOf(0, nowMs() - sinceMs))) {
                hasOpened = true
                if (what == SoundRules.Opening.SONG) song = file
            }
            prepare()
        }
    }

    /** All the short ones: a touch cannot wait for a file. */
    private fun prepare() = speaker.load((Tone.InSet.entries + Tone.Common.DANCE + BeeVoice.all).map(::file)) {}

    /** The page about the sounds: the person hears the piece under the finger, from the motif on. [begins] gets the milliseconds it will sound, 0 for silence. */
    fun hear(piece: Song, begins: (Long) -> Unit) {
        endSong()
        val file = piece.file(language())
        val mine = ++asked
        speaker.load(listOf(file)) {
            // Another piece was touched meanwhile.
            if (mine != asked) return@load
            val isHeard = SoundRules.mayDemonstrate(now) && switches.song && speaker.start(file, MOTIF_MS)
            if (isHeard) song = file
            begins(if (isHeard) speaker.lengthMs(file) - MOTIF_MS else 0)
        }
    }

    /** The same page: a taste of a set, two touches and a drop of honey. */
    fun hear(set: SoundSet) {
        val mine = ++asked
        val taste = listOf(Tone.InSet.TAP to 0L, Tone.InSet.KEY to 160L, Tone.InSet.HONEY to 420L)
        speaker.load(taste.map { it.first.file(set) }) {
            for ((tone, wait) in taste) later(wait) { if (mine == asked && SoundRules.mayDemonstrate(now)) speaker.start(tone.file(set)) }
            prepare()
        }
    }

    /** The page is left: also a piece that is still being read is not heard any more. */
    fun stopHearing() {
        asked++
        endSong()
    }

    /** A finger on a button, a tab or a switch. At once or not at all: a late click is worse than none. */
    fun touch(tone: Tone = Tone.InSet.TAP) {
        if (SoundRules.mayTouch(now, switches) && !speaker.start(file(tone))) speaker.load(listOf(file(tone))) {}
    }

    /** The bee under the finger answers: how she is, in the pitch of her own. */
    fun buzz(agent: String, state: Pane.State) = touch(Tone.Voice(state, agent))

    /** The page about the voices: the person asks to hear this one, whatever the switches say. */
    fun demonstrate(tone: Tone) {
        val file = file(tone)
        speaker.load(listOf(file)) { if (SoundRules.mayDemonstrate(now)) speaker.start(file) }
    }

    /** The song belongs to the hive. Whoever goes to work has quiet. */
    fun endSong() = fadeSong(800)

    /** A tap goes into the hive at once: the sound leaves with the scene. */
    fun leaveOpening() {
        speaker.fade(file(Tone.Common.OPENING), LEAVES_MS)
        fadeSong(LEAVES_MS)
    }

    /** The dance was left early. */
    fun leave(tone: Tone) = speaker.fade(file(tone), LEAVES_MS)

    /** The app is no longer in front. Android would play on behind another app, so everything that lasts ends here. */
    fun leaveApp() {
        asked++
        fadeSong(0)
        for (tone in Tone.Common.entries) speaker.fade(file(tone), 0)
    }

    private fun fadeSong(overMs: Long) {
        song?.let { speaker.fade(it, overMs) }
        song = null
    }

    private companion object {
        const val MOTIF_MS = 1_550L
        const val LEAVES_MS = 450L
    }
}
