package io.github.umitkacar.kovanz.hive

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkText.cleanLine
import io.github.umitkacar.kovanz.search.OldLines

/** What an agent does now, as a person asks for it. Each one is in one of them and in no other. */
internal enum class Doing(@param:StringRes val word: Int) {
    NEEDS_YOU(R.string.state_needs_you), TURN_FAILED(R.string.state_turn_failed), WORKING(R.string.state_working), DONE(R.string.state_done),
    STANDBY(R.string.state_standby), BACKGROUND(R.string.state_background), DOWN(R.string.state_down), UNKNOWN(R.string.state_unknown);

    companion object {
        fun of(pane: Pane): Doing = if (pane.hasFailed) TURN_FAILED else when (pane.look) {
            PaneLook.NEEDS_YOU -> NEEDS_YOU
            PaneLook.WORKING -> WORKING
            PaneLook.DONE -> DONE
            PaneLook.STANDBY -> STANDBY
            PaneLook.BACKGROUND -> BACKGROUND
            PaneLook.DOWN -> DOWN
            else -> UNKNOWN
        }
    }
}

/** The words that somebody looks for. Letters count as in the search of a talk: ı, i, I and İ are one, and so are ş and s. */
internal class Wanted(query: String) {
    private val words = query.split(Regex("\\s+")).map { OldLines.fold(it) }.filter { it.isNotEmpty() }
    val isEmpty: Boolean get() = words.isEmpty()

    /** Each word fits somewhere. [starts]: a text that counts from the beginning of each of its parts, and the sign between two parts. */
    fun fits(texts: List<String>, starts: List<Pair<String, Char>>): Boolean {
        val folded = texts.map { OldLines.fold(it) }
        val parts = starts.map { (text, between) -> OldLines.fold(text) to between }
        return words.all { word -> folded.any { word in it } || parts.any { (text, between) -> text.startsWith(word) || between + word.trimStart(between) in text } }
    }

    /** Where they stand in a text, for the ground behind them. */
    fun anywhere(text: String): List<IntRange> = words.flatMap { OldLines.ranges(it, text) }
    fun fromTheStart(text: String, between: Char): List<IntRange> = anywhere(text).filter { it.first == 0 || text[it.first] == between || text[it.first - 1] == between }
}

/**
 * The search in the hive. It looks only in the reading that the phone has: nothing is asked of the computer, and nothing of what is
 * typed is written down or leaves the phone. For the main thread only.
 */
internal class HiveSearch {
    /** [turn] is another one after each letter, each choice and each pull. */
    class Question(val query: String = "", val doing: Doing? = null, val turn: Int = 0) {
        val wanted = Wanted(query)
        val isEmpty: Boolean get() = wanted.isEmpty && doing == null
    }

    class Section(/** A name for the keys of the list. */ val place: String, val session: Session, val labels: Map<String, String>, val agents: List<Pane>, val shells: List<Pane>)

    class Found(val sections: List<Section>, /** How many are so now, whatever is typed. */ val numbers: Map<Doing, Int>, /** False: there may be more, for a session could not be read. */ val isWhole: Boolean) {
        val count: Int = sections.sumOf { it.agents.size + it.shells.size }
    }

    /** Another program in the same pane is somebody else. */
    private data class Who(val session: String, val pane: String, val agent: AgentId?)

    var isOpen by mutableStateOf(false)
        private set
    var question by mutableStateOf(Question())
        private set
    /** The keyboard comes with the search, and not once more with the way back from her page. */
    var bringsTheKeyboard = false
    private var asked = question
    private var stay = emptySet<Who>()

    fun open() { bringsTheKeyboard = true; isOpen = true }
    fun close() { isOpen = false; asks("", null); stay = emptySet() }
    fun type(query: String) = asks(query, question.doing)
    fun choose(doing: Doing?) = asks(question.query, doing)
    /** The person wants to know who it is now. */
    fun anew() = asks(question.query, question.doing)
    private fun asks(query: String, doing: Doing?) { question = Question(query, doing, question.turn + 1) }

    /**
     * Who fits. Whoever has been found stays until something else is asked, also when she does something else by then: nobody goes away
     * under a finger. [words] are those of the language on the screen.
     */
    fun look(sessions: List<Session>, words: Map<Doing, String>): Found {
        val question = question
        if (question !== asked) { asked = question; stay = emptySet() }
        val numbers = sessions.flatMap { it.panes }.filter { it.isAgent }.groupingBy { Doing.of(it) }.eachCount()
        val places = sessions.keys { it.id }
        val sections = sessions.mapIndexed { i, session ->
            val labels = session.labels
            val (agents, shells) = session.panes.filter { pane -> question.isEmpty || who(session, pane) in stay || fits(question, session, pane, labels.getValue(pane.id), words) }.partition { it.isAgent }
            Section(places[i], session, labels, agents, shells)
        }.filter { it.agents.isNotEmpty() || it.shells.isNotEmpty() }
        // Whoever is in a session that cannot be read just now has not gone.
        val unread = sessions.filter { it.isUnavailable }.map { it.id }.toSet()
        if (!question.isEmpty) stay = sections.flatMap { section -> (section.agents + section.shells).map { who(section.session, it) } }.toSet() + stay.filter { it.session in unread }
        return Found(sections, numbers, sessions.none { it.isUnavailable })
    }

    private fun who(session: Session, pane: Pane) = Who(session.id, pane.id, pane.reach?.agent)

    private fun fits(question: Question, session: Session, pane: Pane, name: String, words: Map<Doing, String>): Boolean {
        val place = cleanLine(session.heading)
        // A shell has a name and nothing to do.
        if (!pane.isAgent) return question.doing == null && question.wanted.fits(listOf(name, place), emptyList())
        val doing = Doing.of(pane)
        if (question.doing != null && question.doing != doing) return false
        return question.wanted.fits(listOf(name, place, cleanLine(pane.task)), listOf(cleanLine(pane.reach?.folder) to '/', words.getValue(doing) to ' '))
    }

    companion object {
        /** With fewer rows everybody is on the glass anyway. */
        const val FROM = 6
    }
}

/** Keeps the search while the phone is turned. */
internal class HiveSearchKeeper : ViewModel() { val search = HiveSearch() }

/** It ends when the person leaves the app or the computer, as the search in a talk does. */
@Composable
internal fun rememberHiveSearch(): HiveSearch {
    val activity = LocalActivity.current as ComponentActivity
    val search = remember(activity) { ViewModelProvider(activity)[HiveSearchKeeper::class.java].search }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (!activity.isChangingConfigurations) search.close() }
    DisposableEffect(search) { onDispose { if (!activity.isChangingConfigurations) search.close() } }
    return search
}

@Composable
internal fun rememberFound(search: HiveSearch, sessions: List<Session>): HiveSearch.Found {
    val words = Doing.entries.associateWith { stringResource(it.word) }
    val question = search.question
    return remember(search, sessions, question, words) { search.look(sessions, words) }
}
