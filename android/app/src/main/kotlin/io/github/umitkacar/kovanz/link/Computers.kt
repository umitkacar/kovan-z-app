package io.github.umitkacar.kovanz.link

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.umitkacar.kovanz.agents.StartsNote
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.happened.SeenMark
import io.github.umitkacar.kovanz.hive.SeenEnds
import io.github.umitkacar.kovanz.link.Offer.Companion.atMost
import io.github.umitkacar.kovanz.talk.TalkMemory
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Where a pairing is written down, and which keys of the phone are wanted after that. */
interface PairedPlace {
    @Throws(IOException::class) fun write(computer: PairedComputer)
    /** The names of all keys in use. Null: nobody can say it now, so none may go. */
    fun keys(): Set<String>?
}

/** Who a computer is: its certificate, the same thing that the line trusts. A name can be given twice, and an address can change. */
val PairedComputer.id: String get() = fingerprint.lowercase()

/**
 * The computers that this phone is paired with (Computers of the iPhone app). One is open at a time, and what belongs to one is kept
 * apart from the others: its pairing with its key, what was written to its agents, the folders that were used last. Reads and writes files.
 */
class Computers(private val folder: File, private val kept: SharedPreferences) : PairedPlace {
    constructor(context: Context) : this(context.noBackupFilesDir, context.applicationContext.getSharedPreferences("computers", Context.MODE_PRIVATE))

    /** The one file of the time when a phone knew one computer. */
    private val old = PairedStore(File(folder, "computer.json"))
    private val oldTalk = File(folder, "talk")
    private fun home(id: String) = File(File(folder, "computers"), id)
    private fun homes() = File(folder, "computers").listFiles { it.isDirectory }.orEmpty().toList()
    fun store(id: String) = PairedStore(File(home(id), "computer.json"))
    fun memory(id: String) = TalkMemory(File(home(id), "talk"))
    /** The same, for whoever gives messages to the computer or asks for them: those belong to one pairing. */
    fun memory(of: PairedComputer) = TalkMemory(File(home(of.id), "talk"), of.device)

    /** What stood in each place when it could be read last. Who was here a moment ago is not gone because of one poor reading. */
    private val lastRead = ConcurrentHashMap<String, PairedComputer>()

    /** What could be read. [isWhole]: that is everything. A pairing that cannot be read now is not a missing one. */
    class Found(val all: List<PairedComputer>, val isWhole: Boolean)

    fun all(): List<PairedComputer> = look().all

    /** By name; two of the same name keep their order. */
    fun look(): Found {
        var isWhole = true
        fun read(place: String, store: PairedStore): PairedComputer? {
            val one = try { store.readNow() } catch (_: IOException) { return lastRead[place].also { if (it == null) isWhole = false } }
            if (one == null) lastRead -= place else lastRead[place] = one
            return one
        }
        val found = homes().mapNotNull { home -> read(home.name, store(home.name))?.takeIf { it.id == home.name } }
        // The old one, as long as it could not be moved: the phone is paired all the same.
        val all = (found + listOfNotNull(read("", old)?.takeIf { one -> found.none { it.id == one.id } })).sortedWith(compareBy({ TalkText.seen(it.name).lowercase() }, { it.id }))
        return Found(all, isWhole)
    }

    /** The one of [all] that was open last, else the first. */
    fun open(all: List<PairedComputer> = all()): PairedComputer? = kept.getString(OPEN, null).let { last -> all.firstOrNull { it.id == last } ?: all.firstOrNull() }
    fun choose(id: String) = kept.edit { putString(OPEN, id) }

    /** Beside the others, or in the place of its own entry and of no other. It is the open one then. */
    @Synchronized override fun write(computer: PairedComputer) {
        val all = all()
        if (all.size >= MOST && all.none { it.id == computer.id }) throw IOException("full")
        store(computer.id).write(computer)
        // What was written to its agents may still lie in the old place. Where it cannot move now, the next start moves it.
        old.read()?.takeIf { it.id == computer.id }?.let { try { moveTalk(File(home(computer.id), "talk")); old.forget(it.key) } catch (_: IOException) { } }
        choose(computer.id)
    }

    override fun keys(): Set<String>? {
        val places = homes().map { store(it.name) }.filter { it.isThere } + listOf(old).filter { it.isThere }
        return places.map { it.read()?.key ?: return null }.toSet()
    }

    /**
     * Takes this pairing off, and with it what was written to its agents. False: it stands there still, and nothing else has changed.
     * A newer pairing with the same computer keeps everything.
     */
    @Synchronized fun forget(computer: PairedComputer): Boolean {
        runCatching { store(computer.id).forget(computer.key) }
        // The old entry of the same computer goes with it, whatever its key, unless a newer pairing stands there.
        runCatching { old.read()?.takeIf { it.id == computer.id && !store(it.id).isThere }?.let { old.forget(it.key) } }
        return all().none { it.key == computer.key }
    }

    /** What was kept for a computer that is no longer here. False: something of it could not be removed. */
    @Synchronized fun clear(id: String): Boolean {
        // One that stands there and cannot be read now may be a newer pairing.
        if (all().any { it.id == id } || try { store(id).readNow(); false } catch (_: IOException) { true }) return true
        // Nor does what was read of it once answer for a new pairing with it.
        lastRead -= id
        kept.edit { if (kept.getString(OPEN, null) == id) remove(OPEN); remove(nameKey(id)); remove(markKey(id)); remove(endsKey(id)); remove(startsKey(id)); for (one in Folder.entries) remove(one.key(id)) }
        return memory(id).clear() && (!home(id).exists() || home(id).deleteRecursively())
    }

    // ---- names

    /** The name that the person gave it, on this phone alone. An empty one takes it back. */
    fun rename(id: String, to: String) {
        val name = TalkText.seen(to).atMost(64)
        kept.edit { if (name.isEmpty()) remove(nameKey(id)) else putString(nameKey(id), name) }
    }

    /** What each is called: never two the same. Where two would be, the address stands behind the name, and where that is not enough, the beginning of the certificate. */
    fun names(all: List<PairedComputer>): Map<String, String> {
        var names = all.associate { it.id to (kept.getString(nameKey(it.id), null) ?: shownName(it.name, it.addresses.first())) }
        for (more in listOf<(PairedComputer) -> String>({ it.addresses.first().toString() }, { it.id.take(8) })) {
            val twice = names.values.groupingBy { it.lowercase() }.eachCount().filterValues { it > 1 }.keys
            names = all.associate { one -> one.id to names.getValue(one.id).let { if (it.lowercase() in twice) "$it · ${more(one)}" else it } }
        }
        return names
    }

    /** What a pairing code would do here. The person reads it before anything happens. */
    enum class Arrival {
        FIRST,
        /** Beside those that are here. */
        NEW,
        /** Its own entry is made anew. */
        KNOWN,
        /** A name that is here already, and another certificate: set up again, or somebody else. */
        NEW_OF_KNOWN_NAME,
        NO_ROOM,
    }

    // ---- the folders on the computer that were used last. Their ids are made from the path alone, so two computers can have the same.

    /** Of the last task, and of the last agent that began. */
    enum class Folder(private val word: String) { TASK("project"), AGENT("agent"); fun key(id: String) = "$word.$id" }
    fun last(which: Folder, id: String): String? = kept.getString(which.key(id), null)
    fun last(which: Folder, id: String, project: String?) = kept.edit { putString(which.key(id), project) }

    // ---- what happened there

    /** How far the person has seen it. */
    fun mark(id: String): SeenMark? = kept.getString(markKey(id), null)?.let(SeenMark::read)
    /** A page that closes because its computer was taken off leaves nothing behind. */
    @Synchronized fun mark(id: String, mark: SeenMark) { if (store(id).isThere || old.isThere) kept.edit { putString(markKey(id), mark.written) } }

    // ---- who was done there

    /** Which ends the person has seen. */
    fun ends(id: String): SeenEnds = kept.getString(endsKey(id), null)?.let(SeenEnds::read) ?: SeenEnds()
    /** Her page can close after its computer was taken off, as that of what happened. */
    @Synchronized fun ends(id: String, seen: SeenEnds) { if (store(id).isThere || old.isThere) kept.edit { putString(endsKey(id), seen.written) } }

    // ---- who may have begun there

    /** The starts whose fate is not known. A start can end after its computer was taken off, and leaves nothing behind then. */
    fun starts(id: String): StartsNote = object : StartsNote() {
        override var written: String?
            get() = kept.getString(startsKey(id), null)
            set(value) = synchronized(this@Computers) { if (store(id).isThere || old.isThere) kept.edit { putString(startsKey(id), value) } }
        // It writes what is not on the disk yet, also with nothing new in it, and only then says so. What was written before tells nobody.
        override suspend fun isKept(): Boolean = withContext(Dispatchers.IO) { (store(id).isThere || old.isThere) && kept.edit().commit() }
    }

    // ---- from the time of one computer

    /**
     * Moves the one old entry to its own place, with what was written to its agents. The old file goes last; whatever fails before
     * that is tried again at the next start, and until then the old entry counts. [tasks]: where the old folders stand.
     */
    @Synchronized fun moveOld(tasks: SharedPreferences) {
        val paired = old.read()
        try {
            if (paired != null) {
                val new = store(paired.id)
                // One that stands there already is the same or a newer one.
                if (new.readNow() == null) new.write(paired)
                moveTalk(File(home(paired.id), "talk"))
                if (kept.getString(OPEN, null) == null) choose(paired.id)
                for ((which, word) in listOf(Folder.TASK to "project", Folder.AGENT to "agent")) tasks.getString(word, null)?.let { if (last(which, paired.id) == null) last(which, paired.id, it) }
                old.forget(paired.key)
            }
            if (old.isGone) tasks.edit { clear() }
        } catch (_: IOException) { }
    }

    private fun moveTalk(new: File) {
        val notes = oldTalk.listFiles() ?: return
        if (!new.isDirectory && !new.mkdirs()) throw IOException()
        for (note in notes) File(new, note.name).let { if (!it.exists() && !note.renameTo(it)) throw IOException() }
        if (!oldTalk.deleteRecursively()) throw IOException()
    }

    /**
     * What nobody is paired with any more: an earlier Unpair could not remove it, or the pairing is damaged. Such a one is in no list, so no
     * person can take it off, and what was written there would stay for ever. False: something of it is still there.
     */
    @Synchronized fun sweep(): Boolean {
        val left = homes().filter { store(it.name).isGone }
        return left.map { clear(it.name) }.all { it } && (!old.isGone || (!oldTalk.exists() || TalkMemory(oldTalk).clear()) && old.clearDamaged())
    }

    companion object {
        const val MOST = 8
        private const val OPEN = "open"
        private fun nameKey(id: String) = "name.$id"
        private fun markKey(id: String) = "seen.$id"
        private fun endsKey(id: String) = "ends.$id"
        private fun startsKey(id: String) = "starts.$id"

        /** [names]: what the computers of [all] are called here. Both the name that a computer gives itself and that of the person can be borrowed by a stranger. */
        fun arrival(offer: Offer, all: List<PairedComputer>, names: Map<String, String>): Arrival {
            if (all.any { it.id == offer.fingerprint.lowercase() }) return Arrival.KNOWN
            if (all.size >= MOST) return Arrival.NO_ROOM
            // As the person sees it: without blanks and hidden signs, in small letters.
            fun plain(name: String?) = TalkText.seen(name).replace(" ", "").lowercase()
            val name = plain(offer.name)
            return if (name.isNotEmpty() && all.any { plain(it.name) == name || plain(names[it.id]) == name }) Arrival.NEW_OF_KNOWN_NAME else if (all.isEmpty()) Arrival.FIRST else Arrival.NEW
        }
    }
}
