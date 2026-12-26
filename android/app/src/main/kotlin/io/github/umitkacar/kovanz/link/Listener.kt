package io.github.umitkacar.kovanz.link

import android.os.SystemClock
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.contract.Purpose
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Waits
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Keeps one call open to one computer and hears whether somebody waits there. It has a key of its own, and its own line with its own
 * clock: what the computer says about the time here changes no signature of the key that acts.
 */
class Listener(
    private val paired: PairedComputer, private val open: () -> PhoneKey,
    private val clock: () -> Long = System::currentTimeMillis, private val ticks: () -> Long = SystemClock::elapsedRealtime,
    private val pauses: Pauses = Pauses(), private val accepts: (Address) -> Boolean = { it.kind != Address.Kind.OTHER }, /** Each answer, also one that says nothing new: whether somebody waits. */ private val heard: (Boolean) -> Unit = {},
) {
    /** Between two calls, after an end of the line at first and at most, and after a refusal for too many calls. The computer takes twenty calls in a minute. [silentMs]: without a line for so long, it is said. [heldMs]: the computer lets a call wait for 240 seconds, so whoever still waits then may wait on a dead way. */
    class Pauses(val leastMs: Long = 4_000, val firstMs: Long = 10_000, val longestMs: Long = 15 * 60_000, val tooOftenMs: Long = 60_000, val silentMs: Long = 120_000, val heldMs: Long = 250_000)

    private var turn: String? = null
    private var beganMs: Long? = null
    private val lines = ConcurrentHashMap<Address, SignedLine>()
    /** Begins when nobody listens, and goes with the next state that the computer tells. A refusal is no line. */
    private var silence: Job? = null
    private var isOut = false

    /** Until the listening is over: the computer has ended it, or the key is gone. [hears]: each new state, and the first one. [reaches]: false after a while without a line, true with the next state. */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun listen(networks: Flow<Long?>, reaches: (Boolean) -> Unit = {}, hears: (Boolean) -> Unit): Unit = coroutineScope {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val key = try { withContext(Dispatchers.IO) { open() } } catch (e: NoSignature) { if (e.why == NoSignature.Why.LOST) return@coroutineScope else null }
            val knock = withContext(Dispatchers.IO) { Knock(paired.fingerprint) }
            val ways = Ways(paired.addresses.first(), paired.addresses.drop(1), scope, accepts = accepts) { address, patienceMs -> knock.isThere(address, patienceMs) }
            // Another network cuts the call that waits on the old one, and the next goes out at once.
            networks.transformLatest<Long?, Unit> { network ->
                breaks(this@coroutineScope, reaches)
                ways.networkChanged(network != null)
                if (network != null) { rounds(this@coroutineScope, ways, key, reaches, hears); emit(Unit) }
            }.firstOrNull()
        } finally { silence?.cancel(); scope.cancel() }
    }

    private fun breaks(scope: CoroutineScope, reaches: (Boolean) -> Unit) {
        if (silence == null) silence = scope.launch { delay(pauses.silentMs); isOut = true; reaches(false) }
    }

    private fun holds(reaches: (Boolean) -> Unit) {
        silence?.cancel()
        silence = null
        if (isOut) { isOut = false; reaches(true) }
    }

    private sealed interface Said {
        class State(val waits: Waits) : Said
        data object Over : Said
        class Later(val leastMs: Long = 0) : Said
    }

    private suspend fun rounds(scope: CoroutineScope, ways: Ways, first: PhoneKey?, reaches: (Boolean) -> Unit, hears: (Boolean) -> Unit) {
        var key = first
        var pause = 0L
        while (true) {
            delay(maxOf(pause, beganMs?.let { it + pauses.leastMs - ticks() } ?: 0))
            beganMs = ticks()
            val said = try {
                val mine = key ?: withContext(Dispatchers.IO) { open() }.also { key = it }
                ask(ways, mine)
            }
            catch (_: NoAnswer) { Said.Later() }
            catch (_: NotTheContract) { Said.Later() }
            catch (e: NoSignature) { if (e.why == NoSignature.Why.LOST) Said.Over else Said.Later() }
            when (said) {
                is Said.State -> {
                    heard(said.waits.somebody)
                    holds(reaches)
                    pause = 0
                    if (said.waits.turn != turn) { turn = said.waits.turn; hears(said.waits.somebody) }
                }
                Said.Over -> return
                // Also when the computer answers and refuses: nobody listens then.
                is Said.Later -> { breaks(scope, reaches); pause = maxOf((pause * 2).coerceIn(pauses.firstMs, pauses.longestMs), said.leastMs) }
            }
        }
    }

    private suspend fun ask(ways: Ways, key: PhoneKey): Said {
        // After a break it asks for the state of now: with the old word the answer could take minutes, and nobody would know whether the line is back.
        // Only the call with the word is held.
        val last = if (silence == null) turn else null
        val answer = ways.reach(isReading = true, doubtMs = if (last == null) Ways.DOUBT_MS else pauses.heldMs) { address ->
            // The first line to an address takes a while to make, and whoever listens may stand on the main thread.
            withContext(Dispatchers.IO) { lines.getOrPut(address) { SignedLine(PinnedLine(address, paired.fingerprint), paired.fingerprint, paired.device, key, clock, Purpose.LISTENS) } }.send(Call.listen(last))
        }
        if (answer.status == 200) return Said.State(Waits.of(answer.bytes))
        return when (answer.reply.refusal?.kind) {
            Refusal.Kind.UNAUTHORIZED -> Said.Over
            Refusal.Kind.TOO_OFTEN -> Said.Later(pauses.tooOftenMs)
            else -> Said.Later()
        }
    }
}
