package io.github.umitkacar.kovanz.joy

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.settings.LanguageStore

/**
 * What the hive sounds like on this phone, its one opening and its dance. It lives above the pages: they are made anew when the phone is
 * turned, and nothing may be heard or seen twice for that. Make it on the main thread.
 */
class Joy(private val app: Context, /** The page is on the glass, also under a question or the shade. */ isInFront: () -> Boolean, /** The switch in Settings. */ dances: () -> Boolean) {
    private val main = Handler(Looper.getMainLooper())
    private val store = SoundStore(app)
    private val language = LanguageStore(app)
    val sounds = Sounds(
        speaker(app), { PhoneSpeaker.surroundings(app, isInFront()) }, { store.choice },
        { language.language.code ?: app.getString(R.string.language) }, SystemClock::elapsedRealtime, { ms, what -> main.postDelayed({ what() }, ms) },
    )

    /** Who wants no movement, or saves the battery, sees no dance either. */
    val dance = Dance(sounds, dances, { opening(app) == OpeningRun.Kind.MOVES }, SystemClock::elapsedRealtime)

    /** The pages about the sounds. */
    val choosing = SoundChoosing(sounds, store.choice, { store.choice = it }, { ms, what -> main.postDelayed({ what() }, ms) })

    /** The opening was seen, or this phone wants none. */
    var hasOpened by mutableStateOf(false); private set
    fun opened() { hasOpened = true }

    /** The scene has begun [goneMs] ago. A sound that is not ready soon after that stays away. */
    fun opens(goneMs: Long) {
        val since = SystemClock.elapsedRealtime() - goneMs
        sounds.open(since) { !hasOpened && SystemClock.elapsedRealtime() - since < EARLY_MS }
    }

    internal companion object {
        private const val EARLY_MS = 1_500L
        /** Only for a test, which waits for no scene. */
        var opening: (Context) -> OpeningRun.Kind = ::openingKind
        /** Only for a test, which hears nothing. */
        var speaker: (Context) -> Speaker = ::PhoneSpeaker
    }
}
