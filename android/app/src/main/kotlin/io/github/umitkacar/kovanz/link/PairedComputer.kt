package io.github.umitkacar.kovanz.link

import android.os.SystemClock
import android.util.AtomicFile
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Keys
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.RequestSigner
import io.github.umitkacar.kovanz.contract.Session
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * What the phone keeps of a pairing. Nothing in it is a secret: [key] is a name in the phone's key store.
 * [addresses] begins with that of the pairing, which always stays; the others are what the computer said about itself.
 */
data class PairedComputer(val addresses: List<Address>, val fingerprint: String, val device: String, val name: String, val key: String) {
    init {
        require(addresses.isNotEmpty())
        // What no call can be signed with is no pairing.
        RequestSigner.check(device, fingerprint)
    }

    /** Only a private address on the same port is learned: a phone never knocks at a place in the open net. */
    fun knowing(named: List<Address>): PairedComputer {
        val first = addresses.first()
        val good = named.filter { it.kind != Address.Kind.OTHER && it.port == first.port }
        return if (good.isEmpty()) this else copy(addresses = (listOf(first) + good).distinct().take(Address.MOST))
    }
}

/** One computer, in a file that no backup takes along: on another phone the key would not be there. */
class PairedStore(private val file: File) : PairedPlace {
    /**
     * One for each place, however many stores are made of it: between a reading and the writing that follows from it nobody else comes. It
     * holds for a reading alone too: Android 10 puts the old file back when somebody reads while the new one is written.
     */
    internal val lock: Any = locks.getOrPut(file.absolutePath) { Any() }
    /** Whether something stands there, also when nobody can read it. */
    val isThere: Boolean get() = file.exists() || File(file.path + ".bak").exists() // Android 10 writes with the old one aside, and an app that ends then leaves only that.
    override fun keys(): Set<String>? = read()?.let { setOf(it.key) }

    /** Null: none, or none that can be read. [readNow] tells the two apart. */
    fun read(): PairedComputer? = try { readNow() } catch (_: IOException) { null }

    /** Null: none, or a damaged one, which no later try reads either. Thrown: one stands there, and it cannot be read now. */
    @Throws(IOException::class) fun readNow(): PairedComputer? = synchronized(lock) { if (!isThere) null else try {
        JSONObject(String(AtomicFile(file).readFully())).run {
            PairedComputer(Address.all(getJSONArray("addresses")).ifEmpty { return null }, getString("fingerprint"), getString("device"), getString("name"), getString("key"))
        }
    } catch (_: JSONException) { null } catch (_: IllegalArgumentException) { null } }

    /** Nobody stands there: none, or a damaged one. One that cannot be read now may stand there all the same. */
    val isGone: Boolean get() = try { readNow() == null } catch (_: IOException) { false }

    /** Takes a damaged one away. False: something stands there still. */
    fun clearDamaged(): Boolean = synchronized(lock) { if (isGone) AtomicFile(file).delete(); !isThere }

    override fun write(computer: PairedComputer): Unit = synchronized(lock) { AtomicFile(file).run {
        val stream = startWrite()
        try {
            stream.write(JSONObject().put("addresses", JSONArray(computer.addresses.map { JSONObject().put("host", it.host).put("port", it.port) })).put("fingerprint", computer.fingerprint)
                .put("device", computer.device).put("name", computer.name).put("key", computer.key).toString().toByteArray())
            finishWrite(stream)
        } catch (e: Exception) { failWrite(stream); throw e }
    } }

    /** For the pairing with this [key] only: a late answer of an older one changes nothing. */
    fun learn(key: String, named: List<Address>): Unit = synchronized(lock) {
        val now = read()?.takeIf { it.key == key } ?: return
        val next = now.knowing(named)
        if (next != now) write(next)
    }

    fun forget(key: String): Unit = synchronized(lock) { if (read()?.key == key) AtomicFile(file).delete() }

    private companion object { val locks = ConcurrentHashMap<String, Any>() }
}

/** The computer said no to a reading. [status]: also when this app does not know the word. */
class Refused(val refusal: Refusal, val status: Int = refusal.kind.status) : Exception(refusal.kind.name)

/**
 * The paired computer, as the app talks to it: over the address that is good now, at home the Wi-Fi and outside Tailscale. [accepts]:
 * an address that may be learned. [isOpen]: the person looks at it; a line that only looks after another computer throws nothing away.
 * It is used until [close].
 */
class Computer(
    private val paired: PairedComputer, private val keys: Keys, private val store: PairedStore,
    private val clock: () -> Long = System::currentTimeMillis, accepts: (Address) -> Boolean = { it.kind != Address.Kind.OTHER }, private val isOpen: Boolean = true,
    /** As in [SignedLine]. */ private val ticks: () -> Long = SystemClock::elapsedRealtime,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val knock by lazy { Knock(paired.fingerprint) }
    private val ways = Ways(paired.addresses.first(), paired.addresses.drop(1), scope, accepts = accepts) { address, patienceMs ->
        withContext(Dispatchers.IO) { knock }.isThere(address, patienceMs)
    }
    /** The address that is used now. */
    val way: StateFlow<Address> get() = ways.way
    private val key by lazy { keys.open(paired.key) }
    /** One for each address. Each finds out for itself how far the clocks are apart; that costs one call more on a new way. */
    private val lines = ConcurrentHashMap<Address, SignedLine>()
    private suspend fun lineTo(address: Address) = lines[address] ?: withContext(Dispatchers.IO) {
        lines.getOrPut(address) { SignedLine(PinnedLine(address, paired.fingerprint), paired.fingerprint, paired.device, key, clock, ticks = ticks) }
    }

    /** While the person looks, and only then: nothing knocks from a pocket. [networks]: another word for each network, null for none. */
    suspend fun watch(networks: Flow<Long?>): Unit = coroutineScope {
        launch { ways.again() }
        networks.collect { ways.networkChanged(it != null) }
    }

    /** The phone belongs to another computer now, or to none. */
    fun close() { scope.cancel(); kept.set(null) }

    /** One look at the computer: its agents, and what it has for the person. */
    data class Look(val sessions: List<Session>, val inbox: Inbox?, /** How long ago the computer made the lists, by its own clock: it has looked anew since and found nothing new. */ val agedMs: Long = 0)

    /** The last whole answer and the computer's word for it: neither is of use without the other. In memory alone. */
    private class Kept(val word: String, val look: Look, val capturedMs: Long?) {
        /** The same look, as old as it is at [nowMs]. */
        fun at(nowMs: Long?) = look.copy(agedMs = if (nowMs == null || capturedMs == null) 0 else (nowMs - capturedMs).coerceAtLeast(0))
    }
    private val kept = AtomicReference<Kept?>()

    /** The last lists go, and what is on its way is not kept: the next look asks for all of it. */
    fun forgets() { forgotten.incrementAndGet(); kept.set(null) }
    private val forgotten = AtomicInteger()

    suspend fun agents(): List<Session> = look().sessions

    /** When nothing is new, the computer says it in one line, and the lists of this look are the very same objects as in the last one. */
    suspend fun look(): Look {
        val before = kept.get()
        look(before)?.let { return it }
        // What the line stands for is not here, or the computer does not take its own word back.
        kept.compareAndSet(before, null)
        return look(null) ?: throw NotTheContract("same")
    }

    /** Null: the answer says nothing without another one. */
    private suspend fun look(before: Kept?): Look? {
        val begun = forgotten.get()
        val reply = signed(Call.agents(before?.word)).reply
        reply.refusal?.let {
            if (before != null && it.kind == Refusal.Kind.BAD_REQUEST) return null
            if (it.kind == Refusal.Kind.UNAUTHORIZED) kept.set(null)
            throw Refused(it, reply.status)
        }
        if (reply.isSame) return before?.takeIf { it.word == reply.state }?.at(reply.capturedMs)
        val sessions = Session.all(reply)
        val named = Address.named(reply)
        ways.learn(named)
        withContext(Dispatchers.IO) { store.learn(paired.key, named) }
        val look = Look(sessions, Inbox.of(reply))
        // One that was asked for earlier and comes later takes nothing away from a newer one.
        kept.compareAndSet(before, reply.state?.let { Kept(it, look, reply.capturedMs) })
        if (forgotten.get() != begun) kept.set(null)
        return look
    }

    /** One signed call. A no of the computer comes back in the [Reply]; thrown is what brought no answer that can be read. */
    suspend fun ask(call: Call): Reply = signed(call).reply

    /** The same before anybody has read it: the answer is a file and no words, or an older computer says it in the words of the first contract. */
    suspend fun load(call: Call): Answer = signed(call)

    /** One look at everything, for a person who asks why something does not work. */
    suspend fun check(): ConnectionReport = ConnectionReport.look(ways::round, { ways.current }) { try { signed(it) } catch (_: NoAnswer) { null } }

    /** The live terminal; [call] is one of [Call.terminal]. It ends as a broken one when its way is dead, and the next one opens over the new way. */
    suspend fun terminal(call: Call): TerminalLink = keyed {
        val address = ways.current
        // Listens before the line is there, so that nothing is missed.
        val gone = scope.async(start = CoroutineStart.UNDISPATCHED) { ways.deaths.first { it == address } }
        try { lineTo(address).terminal(call).apply { endsWith { try { gone.await() } finally { gone.cancel() } } } } catch (e: Throwable) { gone.cancel(); throw e }
    }

    /** Each try is signed anew, by the line of its address. */
    private suspend fun signed(call: Call): Answer = keyed { ways.reach(isReading = call.method == "GET") { lineTo(it).send(call) } }

    /** A key that is lost for good takes the whole pairing with it: the computer knows this phone by nothing else. */
    private suspend fun <T> keyed(work: suspend () -> T): T = try { withContext(Dispatchers.IO) { key }; work() } catch (e: NoSignature) {
        if (e.why == NoSignature.Why.LOST && isOpen) withContext(NonCancellable + Dispatchers.IO) {
            store.forget(paired.key)
            runCatching { keys.forget(paired.key) }
        }
        throw e
    }
}
