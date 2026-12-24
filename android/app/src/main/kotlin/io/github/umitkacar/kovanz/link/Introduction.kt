package io.github.umitkacar.kovanz.link

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** What a computer says when it is asked to bring this phone to another one. */
sealed interface IntroduceResult {
    /** What the QR code of the other computer would have shown. */
    data class Introduced(val offer: Offer) : IntroduceResult
    data class Not(val why: Refusal.Why) : IntroduceResult
    /** Another introduction is under way there. */
    data object Busy : IntroduceResult
    data object NotAllowed : IntroduceResult
    data object NoAnswer : IntroduceResult

    companion object {
        /** The reasons that a person can do something about. Whatever else it says, there is nobody to go to. */
        val REASONS = setOf(Refusal.Why.NO_NAME, Refusal.Why.NO_WAY, Refusal.Why.NO_HOST, Refusal.Why.OFF, Refusal.Why.ITSELF)

        fun of(reply: Reply): IntroduceResult {
            val refusal = reply.refusal ?: return reply.body.optJSONObject("introduced")?.let(Offer::introduced)?.let(::Introduced) ?: Not(Refusal.Why.NO_HOST)
            return when (refusal.kind) {
                Refusal.Kind.NOT_INTRODUCED -> Not(refusal.why?.takeIf { it in REASONS } ?: Refusal.Why.NO_HOST)
                Refusal.Kind.BUSY -> Busy
                Refusal.Kind.UNKNOWN, Refusal.Kind.KOVAN_FAILED, Refusal.Kind.CLOCK, Refusal.Kind.REPEATED -> NoAnswer
                else -> NotAllowed
            }
        }
    }
}

/**
 * One computer brings the phone to another one, by one wish of the person and never two at a time (IntroductionRoom of the iPhone app).
 *
 * The code is confirmed from the start, so from the answer on it counts for whoever has it. That is why the owner is asked before the
 * call and not after it, and why nothing of it is kept or shown. For the main thread only.
 */
class IntroductionRoom(/** The certificate of the computer that brings the phone. */ private val from: String, private val hands: Hands, private val ask: suspend (Call) -> Reply, private val pauseMs: Long = 1_000) {
    enum class Owner { IS_THERE, IS_NOT, HAS_NO_LOCK }

    /** What the app does for it: the lock of the phone, its list of computers and the line to the other one. */
    interface Hands {
        suspend fun owner(): Owner
        fun arrival(offer: Offer): Computers.Arrival
        /** Writes the pairing down too. An [IOException]: it could not. */
        suspend fun pair(offer: Offer): PairedComputer
    }

    sealed interface Failure {
        /** The phone did not see its owner. */
        data object NotYou : Failure
        /** It has nobody to ask. The owner stands here in the place of the person at the other computer, so without a lock nobody is brought. */
        data object NoLock : Failure
        data class Not(val why: Refusal.Why) : Failure
        data object Busy : Failure
        data object NotAllowed : Failure
        data object NoAnswer : Failure
        /** This phone has it already, by its certificate. No key was made and no code was used. */
        data object Known : Failure
        data object NoRoom : Failure
        /** The other computer does not answer this phone: it may stand in another house. [mayBeListed]: the line broke after the call had left. */
        data class OutOfReach(val mayBeListed: Boolean) : Failure
        /** It said no: the code is older than ninety seconds. */
        data object Refused : Failure
        data object NotSaved : Failure
        /** This phone could not make the key for it, or could not sign with it. */
        data class NoKey(val why: NoSignature.Why) : Failure
    }

    sealed interface Phase {
        data object Idle : Phase
        data object AsksOwner : Phase
        data object Calls : Phase
        data object Pairs : Phase
        /** A computer of this name is here already with another certificate. The person decides. */
        data class SameName(val offer: Offer) : Phase
        data class Done(val computer: PairedComputer) : Phase
        data class Failed(val failure: Failure) : Phase
        val isBusy: Boolean get() = this == AsksOwner || this == Calls || this == Pairs
    }

    var phase by mutableStateOf<Phase>(Phase.Idle); private set
    /** Whoever closes the page takes the wish back, as long as no code has been used. */
    private var wish: UUID? = null

    suspend fun begin(name: String) {
        if (phase.isBusy) return
        val id = UUID.randomUUID()
        wish = id
        phase = Phase.AsksOwner
        val owner = hands.owner()
        if (wish != id) return
        if (owner != Owner.IS_THERE) return fails(if (owner == Owner.HAS_NO_LOCK) Failure.NoLock else Failure.NotYou)
        phase = Phase.Calls
        val answer = asked(name, id)
        if (wish != id) return
        when (answer) {
            is IntroduceResult.Introduced -> meet(answer.offer)
            is IntroduceResult.Not -> fails(Failure.Not(answer.why))
            IntroduceResult.Busy -> fails(Failure.Busy)
            IntroduceResult.NotAllowed -> fails(Failure.NotAllowed)
            IntroduceResult.NoAnswer -> fails(Failure.NoAnswer)
        }
    }

    /** The name is borrowed or the computer was set up again: the person has read it and goes on. */
    suspend fun goOn() { (phase as? Phase.SameName)?.let { pair(it.offer) } }

    /** The page is gone. A code that is being used is used to its end: the other computer may have this phone on its list already. */
    fun close() {
        if (phase == Phase.Pairs) return
        wish = null
        phase = Phase.Idle
    }

    private fun fails(why: Failure) { phase = Phase.Failed(why) }

    /** The same id for the same wish: an answer that was lost comes again, and never a second code. */
    private suspend fun asked(name: String, id: UUID): IntroduceResult {
        // After a minute the computer has forgotten the id, and the same one would make a second code.
        val endMs = SystemClock.elapsedRealtime() + AGAIN_MS
        var tries = 0
        while (true) {
            val answer = try { IntroduceResult.of(ask(Call.introduce(id.toString(), name))) } catch (e: CancellationException) { throw e } catch (_: Exception) { IntroduceResult.NoAnswer }
            val mayHelp = answer == IntroduceResult.Busy || answer == IntroduceResult.NoAnswer
            if (!mayHelp || ++tries == TRIES || wish != id || SystemClock.elapsedRealtime() >= endMs) return answer
            delay(pauseMs)
        }
    }

    private suspend fun meet(offer: Offer) {
        if (offer.fingerprint.equals(from, ignoreCase = true)) return fails(Failure.Not(Refusal.Why.ITSELF))
        when (hands.arrival(offer)) {
            Computers.Arrival.KNOWN -> fails(Failure.Known)
            Computers.Arrival.NO_ROOM -> fails(Failure.NoRoom)
            Computers.Arrival.NEW_OF_KNOWN_NAME -> phase = Phase.SameName(offer)
            Computers.Arrival.FIRST, Computers.Arrival.NEW -> pair(offer)
        }
    }

    private suspend fun pair(offer: Offer) {
        phase = Phase.Pairs
        phase = try { Phase.Done(hands.pair(offer)) } catch (e: CancellationException) { throw e }
        catch (e: NoAnswer) { Phase.Failed(Failure.OutOfReach(mayBeListed = e.why == NoAnswer.Why.LINE)) }
        catch (_: IOException) { Phase.Failed(Failure.NotSaved) }
        catch (e: NoSignature) { Phase.Failed(Failure.NoKey(e.why)) }
        catch (_: Exception) { Phase.Failed(Failure.Refused) }
    }

    private companion object { const val TRIES = 3; const val AGAIN_MS = 40_000L }
}
