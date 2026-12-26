package io.github.umitkacar.kovanz.link

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

/**
 * All ways to one computer and the one that is used now (Ways of the iPhone app). At home that is the Wi-Fi, outside Tailscale; the
 * person does not have to know. [answers]: whether the paired computer, known by its certificate, is there, and how many
 * milliseconds to wait for it. [scope] lives as long as the pairing is used: a search goes on when the one who asked for it is gone.
 */
class Ways(
    private val first: Address, learned: List<Address> = emptyList(), private val scope: CoroutineScope, private val graceMs: Long = 150,
    private val accepts: (Address) -> Boolean = { it.kind != Address.Kind.OTHER },
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val answers: suspend (Address, patienceMs: Long) -> Boolean,
) {
    @Volatile var addresses: List<Address> = joined(learned); private set
    private val used = MutableStateFlow(first)
    /** The way of now, for the page about the connection. */
    val way: StateFlow<Address> = used.asStateFlow()
    val current: Address get() = used.value
    /** The addresses that died while another way was found. What waits there will never get an answer. */
    val deaths = MutableSharedFlow<Address>(extraBufferCapacity = Address.MOST)
    private var search: CompletableDeferred<Address?>? = null
    private var hasSeenNetwork = false
    /** Nobody was there: until then no call searches again, and each time a little longer. */
    @Volatile private var quietUntilMs = Long.MIN_VALUE
    @Volatile private var pauseMs = 0L

    private fun joined(more: List<Address>) = (listOf(first) + more.filter { accepts(it) && it.port == first.port }).distinct().take(Address.MOST)

    /** What the computer said about itself just now. The address of the pairing always stays. A list with nothing usable in it changes nothing. */
    @Synchronized fun learn(named: List<Address>) {
        if (named.none { accepts(it) && it.port == first.port }) return
        addresses = joined(if (current in named) named else named + current)
    }

    /** Another network is the moment to look for the way. The state at the start is no change. */
    suspend fun networkChanged(isThere: Boolean) {
        val isChange = hasSeenNetwork
        hasSeenNetwork = true
        if (isChange && isThere) again()
    }

    /** The person has opened the app, or the net is another one: what was silent before may be there now. */
    suspend fun again() {
        pauseMs = 0
        quietUntilMs = Long.MIN_VALUE
        findAnother()
    }

    /** For somebody who only doubts: with one address there is nothing to find. */
    private suspend fun findAnother() { if (addresses.size > 1) find() }

    /**
     * Asks all addresses at the same time and takes the first that answers, with a short grace for the Wi-Fi. Null: the computer is
     * not there, or it was not a moment ago. One search at a time; whoever asks meanwhile gets the same answer.
     */
    suspend fun find(): Address? {
        if (nowMs() < quietUntilMs) return null
        val mine = CompletableDeferred<Address?>()
        val running = synchronized(this) { search ?: mine.also { search = it } }
        fun over(found: Address?) { synchronized(this) { if (search === mine) search = null }; mine.complete(found) }
        // The pairing may be over, before the search has begun or in the middle of it. Whoever waits from outside hears a null then.
        if (running === mine) scope.launch { over(look()) }.invokeOnCompletion { over(null) }
        return running.await()
    }

    /** Every address, each with its own answer. It looks only: the way that is used stays. */
    suspend fun round(): List<Pair<Address, Boolean>> = coroutineScope { addresses.map { one -> async { one to answers(one, PATIENCE_MS) } }.awaitAll() }

    private suspend fun look(): Address? {
        val old = current
        val heard = ask(addresses)
        val best = heard.firstOrNull { it.kind == Address.Kind.WIFI } ?: heard.firstOrNull()
        pauseMs = if (best == null) (pauseMs * 2).coerceIn(PAUSE_MS, LONGEST_PAUSE_MS) else 0
        quietUntilMs = if (best == null) nowMs() + pauseMs else Long.MIN_VALUE
        if (best == null) return null
        if (best != old) {
            used.value = best
            // The old way may still be good, for example Tailscale at home: what runs over it runs on. The new one waits for nobody.
            if (old !in heard) scope.launch { if (!answers(old, FAREWELL_MS)) deaths.emit(old) }
        }
        return best
    }

    /** Who has answered, in their order: until a Wi-Fi is there, or the grace after the first is over, or nobody is left. */
    private suspend fun ask(all: List<Address>): List<Address> = coroutineScope {
        val said = Channel<Address?>(all.size)
        for (one in all) launch { said.send(one.takeIf { answers(one, PATIENCE_MS) }) }
        val heard = mutableListOf<Address>()
        val timer = Channel<Unit>(1)
        var left = all.size
        while (left > 0) {
            val isOver = select {
                said.onReceive { one ->
                    left--
                    if (one != null) {
                        heard += one
                        if (heard.size == 1) launch { delay(graceMs); timer.send(Unit) }
                    }
                    one?.kind == Address.Kind.WIFI
                }
                timer.onReceive { true }
            }
            if (isOver) break
        }
        coroutineContext.cancelChildren()
        heard
    }

    /**
     * One call over the way that is used now. When that is dead, a [isReading] goes once more over the other way: it changes nothing.
     * Whatever may do something, such as a message or an answer, goes a second time only when it surely never left the phone; else the
     * other way is ready for the next call, and the one who sent it decides with its id whether it goes again. A call that has no
     * answer after a while lets the phone look for another way, while it goes on waiting: a dead address reports no error, it is only
     * silent. [doubtMs] is that while: longer for a call that the computer itself keeps waiting when all is well.
     */
    suspend fun <T> reach(isReading: Boolean, doubtMs: Long = DOUBT_MS, once: suspend (Address) -> T): T {
        val address = current
        return try { onWay(address, doubtMs, once) } catch (e: NoAnswer) {
            val next = find()
            // Who is not the paired computer was told nothing, and what was not sent was heard by nobody.
            val mayGoAgain = isReading || e.why != NoAnswer.Why.LINE
            if (next == null || next == address || !mayGoAgain) throw e
            once(next)
        }
    }

    private suspend fun <T> onWay(address: Address, doubtMs: Long, once: suspend (Address) -> T): T = coroutineScope {
        // It listens before the call goes out: a death that nobody hears is not told again.
        val death = async(start = CoroutineStart.UNDISPATCHED) { deaths.first { it == address } }
        val answer = async { runCatching { once(address) } }
        val doubt = launch {
            delay(doubtMs)
            // On its own: whoever has an answer meanwhile does not wait for the end of the search.
            scope.launch { findAnother() }
        }
        val said = select<Result<T>?> {
            answer.onAwait { it }
            death.onAwait { null }
        }
        doubt.cancel()
        death.cancel()
        answer.cancel()
        // It may have been heard before the way died.
        if (said == null) throw NoAnswer(NoAnswer.Why.LINE)
        said.getOrThrow()
    }

    companion object {
        const val PATIENCE_MS = 4_000L
        /** The new way is known: the old one has this long to show that it is still good. */
        const val FAREWELL_MS = 1_200L
        const val DOUBT_MS = 1_000L
        const val PAUSE_MS = 3_000L
        const val LONGEST_PAUSE_MS = 60_000L
    }
}
