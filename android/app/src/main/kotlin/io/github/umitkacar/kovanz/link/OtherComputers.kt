package io.github.umitkacar.kovanz.link

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.hive.HiveStory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** What the phone knows of a computer that is not open. Two things and no more: no name of an agent, no question, no folder. */
sealed interface Glance {
    /** How many agents wait for the person there. */
    data class Answers(val waiting: Int) : Glance
    data object Silent : Glance
    /** It answers, and not with a reading: that it does not know this phone, for example. Whoever opens it reads what is the matter. */
    data object Unclear : Glance
}

/** Looks at the computers that are not open, now and then (OtherComputers of the iPhone app). Of each reading only the count is kept. For the main thread only. */
class OtherComputers(private val connect: (PairedComputer) -> Line) {
    interface Line { suspend fun agents(): List<Session>; fun close() }

    private class Known(val key: String, val line: Line) { var isAsked = false }
    private val known = mutableMapOf<String, Known>()

    /** By computer. One that is not in it has not answered yet, or was not asked. */
    var glances by mutableStateOf(emptyMap<String, Glance>()); private set
    val somebodyWaits: Boolean get() = glances.values.any { it is Glance.Answers && it.waiting > 0 }

    /** Whoever is not among [others] any more, because it was opened, taken off or paired anew, is forgotten at once. */
    fun are(others: List<PairedComputer>) {
        val wanted = others.associate { it.id to it.key }
        for ((id, one) in known.toMap()) if (wanted[id] != one.key) { one.line.close(); known -= id }
        glances = glances.filterKeys { it in known }
        for (one in others) known.getOrPut(one.id) { Known(one.key, connect(one)) }
    }

    /** Asks all of them at the same time, and nobody twice. */
    suspend fun look(others: List<PairedComputer>): Unit = coroutineScope {
        are(others)
        for ((id, one) in known.toMap()) launch { ask(id, one) }
    }

    private suspend fun ask(id: String, one: Known) {
        if (one.isAsked) return
        one.isAsked = true
        try {
            val glance = glance(one.line) ?: return
            // The same pairing still stands there, and nobody has opened it meanwhile.
            if (known[id] === one) glances = glances + (id to glance)
        } finally { one.isAsked = false }
    }

    private suspend fun glance(line: Line): Glance? = try {
        // Counted as in the hive, so that nobody finds another number there.
        Glance.Answers(HiveStory().read(line.agents(), 0).tally.waiting)
    } catch (e: CancellationException) { throw e } catch (e: NoAnswer) { if (e.why == NoAnswer.Why.WRONG_COMPUTER) Glance.Unclear else Glance.Silent } catch (e: NoSignature) {
        // Nobody looks, so nothing was asked.
        if (e.why == NoSignature.Why.AWAY) null else Glance.Unclear
    } catch (_: Exception) { Glance.Unclear }

    companion object { const val PAUSE_MS = 30_000L }
}
