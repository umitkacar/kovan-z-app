package io.github.umitkacar.kovanz.link

import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.ComputerCheck
import io.github.umitkacar.kovanz.contract.ComputerCheck.State
import io.github.umitkacar.kovanz.contract.ComputerCheck.Subject
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.Refusal
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** One look at the connection, from both ends: what the phone reaches, and what the computer says about itself (ConnectionReport of the iPhone app). */
data class ConnectionReport(
    val ways: List<Way>, val word: Word,
    /** Whether an answer that does not fit into one packet arrived too. Null: there was none so large. */
    val large: Boolean? = null,
) {
    data class Way(
        val address: Address,
        /** Whether the paired computer, known by its certificate, answered there just now. */
        val answers: Boolean,
        /** The way that the app uses. */
        val isUsed: Boolean,
    )

    sealed interface Word {
        /** [kovan]: its own version, for a person who asks for help. */
        data class Checks(val checks: List<ComputerCheck>, val kovan: String?) : Word
        /** The program on the computer does not know this call yet. */
        data object OldHost : Word
        data object Clock : Word
        /** It says that it does not know this phone. A busy computer has said so by mistake: nothing is thrown away here. */
        data object Stranger : Word
        /** It answers, but not to this. */
        data object Failed : Word
        /** It is there at one address at least, and its answer to a real call does not arrive. */
        data object Stuck : Word
        data object Silent : Word

        companion object {
            fun of(answer: Answer): Word = try {
                val reply = answer.reply
                when (reply.refusal?.kind) {
                    null -> Checks(ComputerCheck.all(reply), ComputerCheck.kovan(reply))
                    Refusal.Kind.NOT_FOUND -> OldHost
                    Refusal.Kind.CLOCK -> Clock
                    Refusal.Kind.UNAUTHORIZED -> Stranger
                    else -> Failed
                }
            } catch (_: NotTheContract) { Failed }
        }
    }

    /** What a person can do something about, the first thing first. */
    sealed interface Trouble {
        data object Silent : Trouble
        data object Stuck : Trouble
        data object Stranger : Trouble
        data object Clock : Trouble
        data object OldHost : Trouble
        data object Failed : Trouble
        /** Small answers arrive and large ones do not: somewhere on this way large packets are lost. */
        data object Cut : Trouble
        data object KovanOff : Trouble
        data object KovanOld : Trouble
        data object NoClaude : Trouble
        data object NoQuestions : Trouble
        /** Tailscale is open at the computer and does not answer this phone: then it is off in the phone, or signed in elsewhere. */
        data object TailscaleNotHere : Trouble
        /** An address that was served and is not there now. */
        data class Gone(val subject: Subject) : Trouble
        data class NotKnown(val subject: Subject) : Trouble
    }

    fun stateOf(subject: Subject): State? = (word as? Word.Checks)?.checks?.firstOrNull { it.subject == subject }?.state

    val troubles: List<Trouble> get() = when (word) {
        Word.Silent -> listOf(Trouble.Silent)
        Word.Stuck -> listOf(Trouble.Stuck)
        Word.Stranger -> listOf(Trouble.Stranger)
        Word.Clock -> listOf(Trouble.Clock)
        Word.OldHost -> listOf(Trouble.OldHost)
        Word.Failed -> listOf(Trouble.Failed)
        is Word.Checks -> (if (large == false) listOf(Trouble.Cut) else emptyList()) + Subject.entries.mapNotNull(::troubleOf)
    }

    private fun troubleOf(subject: Subject): Trouble? = when (stateOf(subject)) {
        // Also at home, where the Wi-Fi answers: it is said before the person goes out. A silent Wi-Fi outside is no trouble.
        State.OK -> Trouble.TailscaleNotHere.takeIf { subject == Subject.TAILSCALE && ways.any { it.address.kind == Address.Kind.TAILSCALE && !it.answers } }
        State.UNUSED -> null
        State.OFF -> when (subject) {
            Subject.KOVAN -> Trouble.KovanOff
            Subject.CLAUDE -> Trouble.NoClaude
            Subject.QUESTIONS -> Trouble.NoQuestions
            Subject.WIFI, Subject.TAILSCALE -> Trouble.Gone(subject)
        }
        State.OLD -> if (subject == Subject.KOVAN) Trouble.KovanOld else Trouble.NotKnown(subject)
        State.UNKNOWN, null -> Trouble.NotKnown(subject)
    }

    internal companion object {
        /** No packet on the way holds more than this. */
        const val PACKET = 1_500

        /**
         * [round]: every address, and whether the computer answers there. [ask]: null when no answer came. One lost answer proves nothing:
         * the large one is asked for again when the small one has arrived.
         */
        suspend fun look(round: suspend () -> List<Pair<Address, Boolean>>, current: () -> Address, ask: suspend (Call) -> Answer?): ConnectionReport = coroutineScope {
            val heard = async { round() }
            val first = async { ask(Call.agents()) }
            val said = ask(Call.check())
            val agents = first.await() ?: if (said != null) ask(Call.agents()) else null
            val all = heard.await()
            val used = current()
            ConnectionReport(
                all.map { (address, isThere) -> Way(address, isThere, isUsed = said != null && address == used) },
                if (said != null) Word.of(said) else if (all.any { it.second }) Word.Stuck else Word.Silent,
                if (said == null) null else if (agents == null) false else if (agents.bytes.size > PACKET) true else null,
            )
        }
    }
}
