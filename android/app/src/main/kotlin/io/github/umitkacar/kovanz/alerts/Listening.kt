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
import io.github.umitkacar.kovanz.link.id
import java.util.concurrent.ConcurrentHashMap

/**
 * With which computers this phone listens, and with which key. Each entry belongs to one pairing, known by the name of its key that
 * acts. Where a new pairing takes the place of one that listened, it is written down that its alerts are lost ([isLost]), until they are
 * on again or the person knows it. Nothing here is a secret. Reads and writes files.
 */
class Listening(private val kept: SharedPreferences, private val keys: Keys, private val computers: Computers) {
    constructor(context: Context) : this(context.applicationContext.getSharedPreferences("listens", Context.MODE_PRIVATE), makeKeys(), Computers(context))

    enum class State { OFF, ON, /** The computer has ended it, and the person has not switched it on again. */ ENDED }

    fun state(pairing: String): State = when (word(pairing)?.substringBefore(' ')) { ON -> State.ON; ENDED, HEARD -> State.ENDED; else -> State.OFF }
    private fun word(pairing: String) = kept.getString(pairing, null)
    private fun name(pairing: String) = word(pairing)?.split(' ')?.getOrNull(1)
    /** The computer of an entry that listens. One of an older version has it from the next [sweep] on. */
    private fun computer(pairing: String) = word(pairing)?.split(' ')?.getOrNull(2)

    /** A new key for this pairing. It listens only when the computer has taken it ([begin]). */
    @Synchronized @Throws(NoSignature::class) fun prepare(pairing: String): PhoneKey {
        val before = name(pairing)
        val name = keys.make()
        // Written down before anybody else hears of it: so whatever ends now, the key is found and goes.
        kept.edit(commit = true) { putString(pairing, "$ASKED $name"); leaves(before) }
        before?.let(::drop)
        return keys.open(name)
    }

    /** False: the pairing is gone meanwhile, and its key with it. */
    @Synchronized fun begin(pairing: String): Boolean {
        val name = name(pairing) ?: return false
        val computer = computers.all().firstOrNull { it.key == pairing }?.id
        kept.edit(commit = true) { putString(pairing, listOfNotNull(ON, name, computer).joinToString(" ")); remove(LOST + pairing) }
        return true
    }

    /** Its alerts were on, a new pairing with the same computer took its place, and they are not on again. */
    fun isLost(pairing: String): Boolean = kept.contains(LOST + pairing)
    /** The person knows it, or has decided anew. */
    @Synchronized fun knowsLost(pairing: String) { if (isLost(pairing)) kept.edit(commit = true) { remove(LOST + pairing) } }

    /** At once, whether the computer is in reach or not: without this half nobody listens with the other one. */
    @Synchronized fun forget(pairing: String) {
        val name = name(pairing)
        kept.edit(commit = true) { remove(pairing); leaves(name) }
        name?.let(::drop)
    }

    /** The computer has ended it. */
    @Synchronized fun end(pairing: String) {
        if (state(pairing) != State.ON) return
        val name = name(pairing)
        kept.edit(commit = true) { putString(pairing, ENDED); leaves(name) }
        name?.let(::drop)
    }

    /** What belongs to no pairing goes. [isStart]: so does what was never finished. A pairing that cannot be read now keeps its own. */
    @Synchronized fun sweep(isStart: Boolean = false) {
        for (entry in kept.all.keys.filter { it.startsWith(GONE) }) drop(entry.removePrefix(GONE))
        val pairings = computers.keys() ?: return
        val ids = computers.all().filter { it.key in pairings }.associate { it.key to it.id }
        for (entry in kept.all.keys.filterNot { it.startsWith(GONE) }) {
            val pairing = entry.removePrefix(LOST)
            if (pairing in pairings) {
                if (entry != pairing) continue
                if (isStart && word(pairing)?.startsWith(ASKED) == true) forget(pairing)
                else if (state(pairing) == State.ON && computer(pairing) == null) ids[pairing]?.let { id -> kept.edit(commit = true) { putString(pairing, "$ON ${name(pairing)} $id") } }
                continue
            }
            val computer = if (entry != pairing) word(entry) else if (state(pairing) == State.ON) computer(pairing) else null
            val next = ids.entries.firstOrNull { it.value == computer }?.key
            // In one step: so it is said once, also when the old key cannot be taken away now, and whatever ends in this moment.
            kept.edit(commit = true) {
                if (next != null && state(next) != State.ON) putString(LOST + next, computer)
                if (entry != pairing) remove(entry) else name(pairing)?.let { putString(pairing, "$ASKED $it") }
            }
            if (entry == pairing) forget(pairing)
        }
    }

    /** One that this phone listens to. */
    class Ear(val paired: PairedComputer, val open: () -> PhoneKey)

    fun ears(): List<Ear> = computers.all().filter { state(it.key) == State.ON }.mapNotNull { one -> name(one.key)?.let { name -> Ear(one) { keys.open(name) } } }
    /** The person has read that the computer has ended it. False: there was nothing to read, or they knew it. */
    @Synchronized fun hears(pairing: String): Boolean {
        if (word(pairing) != ENDED) return false
        kept.edit(commit = true) { putString(pairing, HEARD) }
        return true
    }

    /** The pairings where the computer has ended it and the person has not heard of it yet. */
    fun ended(): Set<String> = computers.all().map { it.key }.filter { word(it) == ENDED }.toSet()
    /** The same as a yes or no, without a look at the pairings: for the main thread. */
    val isUnread: Boolean get() = kept.all.values.any { it == ENDED }
    val isAny: Boolean get() = kept.all.values.any { it is String && it.startsWith("$ON ") }

    /** Nobody listens with this key any more. Its name is written down before it goes: the key store may not take it away now. */
    private fun SharedPreferences.Editor.leaves(name: String?) { if (name != null) putString(GONE + name, "") }
    /** Where the key store does not take it away, its name stays for the next [sweep]. */
    private fun drop(name: String) { if (runCatching { keys.forget(name) }.isSuccess) kept.edit { remove(GONE + name) } }

    companion object {
        private const val ASKED = "asked"
        private const val ON = "on"
        private const val ENDED = "ended"
        private const val HEARD = "heard"
        /** Before the name of a pairing, with its computer. */
        private const val LOST = "lost "
        /** Before the name of a key that is to go. */
        private const val GONE = "gone "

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
            if (isAny) return try { context.startForegroundService(service); true } catch (_: IllegalStateException) { false }
            // Its standing notice goes with it, and what stood there of another computer. Where none ran, it was said before.
            val hasRun = context.stopService(service)
            if (!Listening(context).isUnread) Notices(context).forgetLast() else if (hasRun) Notices(context).last()
            return true
        }
    }
}
