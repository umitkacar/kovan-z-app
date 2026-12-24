package io.github.umitkacar.kovanz.talk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.HerCommand
import io.github.umitkacar.kovanz.contract.HerCommand.Origin
import io.github.umitkacar.kovanz.search.OldLines.Companion.fold

/** What a person can write to an agent with a "/" in front. Nothing here throws but the end of the page (cancellation). */
fun interface CommandsWay {
    /** Null: this computer has no list, or nobody knows. */
    suspend fun commands(agent: AgentId): List<HerCommand>?
}

/** The commands of one agent as her computer named them last (HerCommands of the iPhone app). None: there is nothing to show, and nothing is said about it. */
class HerCommands(private val agent: AgentId, private val way: CommandsWay) {
    var all by mutableStateOf<List<HerCommand>>(emptyList())
        private set

    /** What is known stays when no answer comes. */
    suspend fun read() { way.commands(agent)?.let { all = it } }

    companion object {
        /** So many stand above the field. */
        private const val HINTS = 4

        /** In the order of the computer, those of the project first and apart from the others. */
        fun groups(all: List<HerCommand>): List<Pair<Origin, List<HerCommand>>> =
            Origin.entries.map { origin -> origin to all.filter { it.origin == origin } }.filter { it.second.isNotEmpty() }

        /** Whatever has these words in its name or in its sentence, as a person writes them. */
        fun search(text: String, all: List<HerCommand>): List<HerCommand> {
            val words = text.split('/', ' ', '\n', '\t', '\u00A0').filter { it.isNotBlank() }.map { fold(it) }
            return if (words.isEmpty()) all else all.filter { one -> fold(one.name + " " + one.about).let { its -> words.all { it in its } } }
        }

        /** While the person writes the name itself: "/re" finds "review". None as soon as a blank stands behind it, since no name has one. */
        fun beginning(draft: String, all: List<HerCommand>, most: Int = HINTS): List<HerCommand> = all.filter { isBegun(it, draft) }.take(most)

        private fun isBegun(one: HerCommand, draft: String): Boolean {
            if (!draft.startsWith("/")) return false
            val wanted = fold(draft.drop(1))
            // A command of a plugin is known by its last part too: "look-up" of "docs:look-up".
            return fold(one.name).startsWith(wanted) || one.name.split(':').any { fold(it).startsWith(wanted) }
        }

        /** What a tap makes of the field. It sends nothing. The beginning of the name gives way to the whole; other words of the person stay behind it. */
        fun written(one: HerCommand, draft: String): String = "/${one.name} " + if (isBegun(one, draft)) "" else draft
    }
}
