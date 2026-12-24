package io.github.umitkacar.kovanz.alerts

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.umitkacar.kovanz.contract.Keys
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.contract.PhoneKeys
import io.github.umitkacar.kovanz.link.Computers
import io.github.umitkacar.kovanz.link.PairedComputer
import java.util.concurrent.ConcurrentHashMap

/**
 * With which computers this phone listens, and with which key. Each entry belongs to one pairing, known by the name of its key that
 * acts: a new pairing with the same computer has none. Nothing here is a secret. Reads and writes files.
 */
class Listening(private val kept: SharedPreferences, private val keys: Keys, private val computers: Computers) {
    constructor(context: Context) : this(context.applicationContext.getSharedPreferences("listens", Context.MODE_PRIVATE), makeKeys(), Computers(context))

    enum class State { OFF, ON, /** The computer has ended it, and the person has not heard of it yet. */ ENDED }

    fun state(pairing: String): State = when (word(pairing)?.substringBefore(' ')) { ON -> State.ON; ENDED -> State.ENDED; else -> State.OFF }
    private fun word(pairing: String) = kept.getString(pairing, null)
    private fun name(pairing: String) = word(pairing)?.substringAfter(' ', "")?.ifEmpty { null }

    /** A new key for this pairing. It listens only when the computer has taken it ([begin]). */
    @Synchronized @Throws(NoSignature::class) fun prepare(pairing: String): PhoneKey {
        val before = name(pairing)
        val name = keys.make()
        // Written down before anybody else hears of it: so whatever ends now, the key is found and goes.
        kept.edit(commit = true) { putString(pairing, "$ASKED $name") }
        before?.let(::drop)
        return keys.open(name)
    }

    /** False: the pairing is gone meanwhile, and its key with it. */
    @Synchronized fun begin(pairing: String): Boolean {
        val name = name(pairing) ?: return false
        kept.edit(commit = true) { putString(pairing, "$ON $name") }
        return true
    }

    /** At once, whether the computer is in reach or not: without this half nobody listens with the other one. */
    @Synchronized fun forget(pairing: String) {
        val name = name(pairing)
        if (name == null || drop(name)) kept.edit(commit = true) { remove(pairing) }
    }

    /** The computer has ended it. */
    @Synchronized fun end(pairing: String) {
        if (state(pairing) != State.ON) return
        name(pairing)?.let(::drop)
        kept.edit(commit = true) { putString(pairing, ENDED) }
    }

    /** What belongs to no pairing goes. [isStart]: so does what was never finished. A pairing that cannot be read now keeps its own. */
    @Synchronized fun sweep(isStart: Boolean = false) {
        val pairings = computers.keys() ?: return
        for (pairing in kept.all.keys.toList()) if (pairing !in pairings || isStart && word(pairing)?.startsWith(ASKED) == true) forget(pairing)
    }

    /** One that this phone listens to. */
    class Ear(val paired: PairedComputer, val open: () -> PhoneKey)

    fun ears(): List<Ear> = computers.all().filter { state(it.key) == State.ON }.mapNotNull { one -> name(one.key)?.let { name -> Ear(one) { keys.open(name) } } }
    val isAny: Boolean get() = kept.all.values.any { it is String && it.startsWith("$ON ") }

    /** False: the key store did not take it away, and the entry stays for the next [sweep]. */
    private fun drop(name: String) = runCatching { keys.forget(name) }.isSuccess

    companion object {
        private const val ASKED = "asked"
        private const val ON = "on"
        private const val ENDED = "ended"

        /** Another one only for a test on a computer, which has no key store of Android. */
        internal var makeKeys: () -> Keys = { PhoneKeys.listening() }

        /** Whether the person has the app before them: then the hive itself says who waits. */
        @Volatile internal var isAppInFront = false

        /** The pairings where somebody waits now, as the open calls say; the one that was heard first stands first. In memory alone, and in no notice. */
        @Volatile internal var waiting: List<String> = emptyList()
        /** When each computer has last answered this phone's listening, by its pairing, on the clock that only goes on. In memory alone. */
        internal val heardMs = ConcurrentHashMap<String, Long>()

        /** Lets the service look again at what is written down, or end, and the start of the phone with it. False: Android does not let it begin now. */
        fun wake(context: Context, isAny: Boolean): Boolean {
            ListensAgain.isWanted(context, isAny)
            val service = Intent(context, ListeningService::class.java)
            return try { if (isAny) context.startForegroundService(service) else context.stopService(service); true } catch (_: IllegalStateException) { false }
        }
    }
}
