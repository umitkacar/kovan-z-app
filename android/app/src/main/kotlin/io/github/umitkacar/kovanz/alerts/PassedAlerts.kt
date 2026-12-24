package io.github.umitkacar.kovanz.alerts

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.PassedOn
import io.github.umitkacar.kovanz.link.Answer
import io.github.umitkacar.kovanz.link.NoAnswer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * For whom the open computer sends alerts on. They wake iPhones: this phone listens to each computer itself and needs nobody for it.
 * Whoever has only this phone still sees here what their computer does for another one, and can end it. For the main thread only.
 */
class PassedAlerts(private val scope: CoroutineScope, private val load: suspend (Call) -> Answer) {
    /** What the computer said the last time. Its silence takes nothing away. */
    var all by mutableStateOf<List<PassedOn>>(emptyList()); private set
    var isBusy by mutableStateOf(false); private set
    /** Why the last end did not work. */
    var word by mutableStateOf<Int?>(null); private set
    /** An older list never comes after a newer one. */
    private var asked = 0

    fun read() { if (!isBusy) scope.launch { hears() } }

    /** Null: nobody has said it. An older computer says nothing of it either. */
    private suspend fun hears(): List<PassedOn>? {
        val mine = ++asked
        val now = try { PassedOn.all(load(Call.passes()).reply) } catch (_: NoAnswer) { null } catch (_: NotTheContract) { null } catch (_: NoSignature) { null }
        if (now != null && mine == asked) all = now
        return now
    }

    fun end(one: PassedOn) {
        if (isBusy) return
        isBusy = true
        word = null
        scope.launch {
            // Whoever leaves the page in the middle of it finds the list of afterwards.
            withContext(NonCancellable) {
                val trouble = try { if (load(Call.endPassing(one.id)).reply.isEnded) null else R.string.the_computer_does_not_allow_it }
                catch (_: NoAnswer) { R.string.computer_does_not_answer }
                catch (_: NotTheContract) { R.string.the_computer_does_not_allow_it }
                catch (_: NoSignature) { R.string.could_not_sign }
                val now = hears()
                if (trouble == null && now == null) all = all - one
                // The answer was lost, and the list says that it is gone all the same.
                word = trouble.takeIf { now == null || one.id in now.map(PassedOn::id) }
            }
            isBusy = false
        }
    }
}
