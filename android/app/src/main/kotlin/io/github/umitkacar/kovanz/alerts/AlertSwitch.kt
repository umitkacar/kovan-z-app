package io.github.umitkacar.kovanz.alerts

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.link.Answer
import io.github.umitkacar.kovanz.link.NoAnswer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Once. False: nobody knows whether the computer has heard it. */
internal suspend fun tellsOff(load: suspend (Call) -> Answer): Boolean =
    try { val answer = load(Call.listenOff()); answer.status == 404 || answer.reply.run { refusal == null && !listens } }
    catch (_: NoAnswer) { false } catch (_: NotTheContract) { false } catch (_: NoSignature) { false }

/**
 * The switch of one computer. Both of its calls are signed by the key that acts, so by a person who has the phone open before them.
 * [load] sends one to this computer; [wake] tells the service to look again.
 */
class AlertSwitch(val pairing: String, private val listening: Listening, private val scope: CoroutineScope, private val load: suspend (Call) -> Answer, private val wake: (isAny: Boolean) -> Unit) {
    var isOn by mutableStateOf(false); private set
    /** A call is on its way. */
    var isBusy by mutableStateOf(false); private set
    /** What the person has to know: why it did not work, or what is left at the computer. */
    var word by mutableStateOf<Int?>(null); private set

    /** What the computer does for others stands on the same page, and has nothing to do with this switch. */
    val passed = PassedAlerts(scope, load)

    /** What is written down now. The computer may have ended it while the app was closed. */
    fun look() { if (!isBusy) scope.launch { val state = withContext(Dispatchers.IO) { listening.state(pairing) }; if (!isBusy) shows(state) } }

    private fun shows(state: Listening.State) {
        isOn = state == Listening.State.ON
        if (state == Listening.State.ENDED) word = R.string.computer_ended_alerts else if (word == R.string.computer_ended_alerts) word = null
    }

    /** The person has the word before them that the computer has ended it. No notice need say it any more. */
    fun isRead() { scope.launch { withContext(Dispatchers.IO) { if (listening.hears(pairing)) listening.isAny else null }?.let(wake) } }

    /** They were on, and the phone may not show them any more: nothing is switched on, and the page says why. */
    fun cannot(why: Int) { if (!isBusy) word = why }

    /** Null: a call is on its way already. */
    fun turn(on: Boolean): Job? {
        if (isBusy) return null
        isBusy = true
        isOn = on
        word = null
        return scope.launch {
            if (!on) withContext(Dispatchers.IO) { listening.knowsLost(pairing) }
            // Whoever leaves the page in the middle of it does not leave half a listening behind.
            withContext(NonCancellable) {
                word = if (on) begins() else ends()
                val (state, isAny) = withContext(Dispatchers.IO) { listening.state(pairing) to listening.isAny }
                isOn = state == Listening.State.ON
                wake(isAny)
            }
            isBusy = false
        }
    }

    private suspend fun begins(): Int? {
        // The word was lost on the way back: the computer may have taken the key.
        var isDoubtful = false
        val trouble = try {
            val key = withContext(Dispatchers.IO) { listening.prepare(pairing).publicKey }
            val answer = load(Call.listenOn(key))
            // An older host answers in the words of the first contract.
            if (answer.status == 404) R.string.alerts_need_newer_host
            else if (answer.reply.refusal == null && answer.reply.listens) { if (withContext(Dispatchers.IO) { listening.begin(pairing) }) null else R.string.alerts_not_switched }
            else R.string.alerts_not_switched
        }
        catch (e: NoAnswer) { isDoubtful = e.why == NoAnswer.Why.LINE; R.string.computer_does_not_answer }
        catch (_: NotTheContract) { isDoubtful = true; R.string.alerts_not_switched }
        catch (_: NoSignature) { R.string.could_not_sign }
        if (trouble != null) withContext(Dispatchers.IO) { listening.forget(pairing) }
        if (!isDoubtful) return trouble
        // Once, and not until it answers: nobody can listen with the key any more.
        return if (tellsOff(load)) R.string.alerts_not_switched else R.string.computer_may_list_it
    }

    private suspend fun ends(): Int? {
        // First here: from now on nobody can listen with it, whatever the computer says.
        val isAny = withContext(Dispatchers.IO) { listening.forget(pairing); listening.isAny }
        wake(isAny)
        return if (tellsOff(load)) null else R.string.computer_not_told
    }
}
