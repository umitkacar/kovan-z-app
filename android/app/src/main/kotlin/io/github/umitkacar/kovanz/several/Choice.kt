package io.github.umitkacar.kovanz.several

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Pane.State
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.share.Shared
import io.github.umitkacar.kovanz.talk.TalkRead

/** What becomes of a message to one of several, if it is sent now. */
internal enum class Gets {
    AT_ONCE,
    /** The computer keeps it for her. */
    WHEN_FREE,
    /** A question stands on her screen, and nothing is given into it. */
    ASKS,
    /** It is not certain what became of an earlier one, and that would hold this one back. */
    IN_DOUBT,
    /** Nobody can write to her from here, or the computer keeps nothing for her. */
    NOT_FROM_HERE,
    /** She is not in the hive any more, or another program is in her pane. */
    ENDED;

    val canBe: Boolean get() = this == AT_ONCE || this == WHEN_FREE

    companion object {
        fun of(pane: Pane, isInDoubt: Boolean): Gets {
            val reach = pane.reach
            return when {
                pane.state == State.BLOCKED || reach?.asks == true -> ASKS
                pane.agent == null || reach == null || !reach.canType || !reach.hasTalk || !reach.keeps -> NOT_FROM_HERE
                isInDoubt -> IN_DOUBT
                pane.state == State.IDLE || pane.state == State.DONE || pane.hasFailed -> AT_ONCE
                // Also whoever has a draft at the computer, and whoever could not be read.
                else -> WHEN_FREE
            }
        }
    }
}

/** How she stands now. Behind each turn she may have said or asked something. */
internal val Pane.stands: Any get() = Triple(state, reach?.turn, reach?.doneMs)

/** What she has said last. [text] is null when it could not be read. */
internal data class LastWords(val text: String?, /** Or perhaps one: a text to all could be taken for the answer. It is a hint and no wall, for `shall I go on.` has no mark. */ val isQuestion: Boolean, /** Of the message: the same question asked again is another one. */ val id: String? = null,
    /** From which talk they are ([TalkPage.source][io.github.umitkacar.kovanz.contract.TalkPage.source]). Null: none could be read. */ val talk: String? = null) {
    /** A mark stands in it. Else it only counts as a question: it is cut, or nobody could read it. */
    val asks: Boolean get() = text.orEmpty().any { it in marks }

    companion object {
        val marks = setOf('?', '？', '؟')
        private val unread = LastWords(null, isQuestion = true)

        /** The whole message is looked at: `Which one do you want?` often stands above a list. */
        fun of(read: TalkRead): LastWords {
            val page = (read as? TalkRead.Page)?.page ?: return unread
            // Several texts of one answer bear the same time. The last of them is her last word.
            val last = page.items.filter { it.who == TalkItem.Who.AGENT && it.text != null }.reduceOrNull { last, next -> if (next.atMs >= last.atMs) next else last }
                ?: return if (page.hasMore) unread.copy(talk = page.source) else LastWords("", isQuestion = false, talk = page.source)
            val text = last.text.orEmpty()
            return LastWords(text, isQuestion = last.isCut || text.any { it in marks }, id = last.id, talk = page.source)
        }
    }
}

/** Why a text does not go to several. */
internal enum class NotForSeveral {
    EMPTY,
    /** Claude Code does something with it, instead of reading it. */
    COMMAND,
    /** `Yes, do it`: it can be taken for an answer. */
    SHORT;

    companion object {
        private const val SHORTEST = 4
        private val between = Regex("[\\s\\p{Z}]+")

        /** Null: it can go. */
        fun of(text: String): NotForSeveral? {
            val seen = TalkText.clean(text).trim()
            return when {
                seen.isEmpty() -> EMPTY
                Shared.isCommand(seen) -> COMMAND
                seen.split(between).count { word -> word.any(Char::isLetterOrDigit) } < SHORTEST -> SHORT
                else -> null
            }
        }
    }
}

/**
 * Who gets a message to several. All of them are of the open computer, and nobody comes to them later. The order stands still from the
 * beginning, whatever becomes of a tick. Whom one ticked the last time is not kept, on purpose: today's are looked at.
 * For the main thread only.
 */
internal class Choice(found: List<Pair<Session, List<Pane>>>, /** Who may be ticked at first. Null: everybody. */ private val first: Set<AgentId>? = null, private val isInDoubt: (AgentId) -> Boolean) {
    data class Person(
        val session: Session, val pane: Pane, val gets: Gets,
        /** Null: they are not read yet. */ val words: LastWords? = null,
        val isTicked: Boolean = false,
        /** She had a tick, and it was taken away from her. */ val lost: Lost? = null,
        /** How she stood when her words were asked for. */ val readAt: Any? = null,
        /** The talk whose words stood there when the last page opened. Whoever begins anew after that gets nothing in the new one. */ val talk: String? = null,
    ) {
        /** How it was at that moment. She may stand otherwise by now. */
        data class Lost(val gets: Gets, val words: LastWords?)

        val agent: AgentId? get() = pane.reach?.agent
        val hasLostIt: Boolean get() = lost != null
        val stands: Any get() = pane.stands
        /** Her words are those of now. */
        val isRead: Boolean get() = words != null && readAt == stands
        /** Before her words are read nobody can choose her. */
        val canBeTicked: Boolean get() = gets.canBe && words != null
    }

    /** A window can stand in two sessions of the computer. Whoever is in it stands here once, and gets it once. */
    var people by mutableStateOf(found.flatMap { (session, panes) -> panes.map { pane -> person(session, pane) } }.distinctBy { it.agent ?: key(it) })
        private set

    /** Those who were ticked when the person went on to write, in their places. Null: they still choose. */
    private var writtenTo by mutableStateOf<Set<Any>?>(null)
    val isWriting: Boolean get() = writtenTo != null
    /** All of it stands there once more before it goes: the words, the names and the number. */
    var looksOnce by mutableStateOf(false)
        private set
    /** From the page for writing on nobody goes away without a word. */
    val names: List<Person> get() = people.filter { key(it) in writtenTo.orEmpty() }

    /** With more than fit nobody is ticked at first: the app never cuts the list by itself. */
    val isTooMany = people.count { it.gets.canBe } > MOST
    /** One of them would have got a tick by itself, and there was no room any more. */
    var isOneLeftOut by mutableStateOf(false)
        private set
    /** The person has taken all ticks away. None comes by itself any more. */
    private var isEmptied = false
    val ticked: List<Person> get() = people.filter { it.isTicked }
    val isFull: Boolean get() = ticked.size >= MOST

    private fun person(session: Session, pane: Pane) = Person(session, pane, Gets.of(pane, pane.reach?.agent?.let(isInDoubt) == true))
    /** Another program in the same pane is somebody else. */
    private fun key(of: Person): Any = Triple(of.session.id, of.pane.id, of.agent)
    private fun change(one: Person, to: (Person) -> Person) { people = people.map { if (key(it) == key(one)) to(it) else it } }

    /** False: no more fit. */
    fun tick(one: Person, isTicked: Boolean): Boolean {
        val now = people.firstOrNull { key(it) == key(one) } ?: return true
        if (isTicked && !now.isTicked && isFull) return false
        change(now) { it.copy(isTicked = isTicked && it.canBeTicked, lost = null) }
        return true
    }

    fun untickAll() {
        isEmptied = true
        isOneLeftOut = false
        people = people.map { it.copy(isTicked = false, lost = null) }
    }

    /** A new reading of the hive. Who is not in it any more keeps her place. */
    fun update(sessions: List<Session>) {
        val now = sessions.flatMap { session -> session.panes.map { person(session, it) } }.associateBy(::key)
        // A session that could not be read says nothing about those in it.
        val unread = sessions.filter { it.isUnavailable }.map { it.id }.toSet()
        people = people.map { old ->
            val new = now[key(old)]
            when {
                new != null -> old.copy(session = new.session, pane = new.pane, gets = new.gets)
                old.session.id in unread -> old
                else -> old.copy(gets = Gets.ENDED)
            }.let { if (it.isTicked && !it.gets.canBe) it.copy(isTicked = false, lost = Person.Lost(it.gets, it.words)) else it }
        }
    }

    /** Her last words have been read, for the first time or again. [stands]: how she stood when they were asked for. */
    fun read(agent: AgentId, read: TalkRead, stands: Any? = people.firstOrNull { it.agent == agent }?.stands) {
        val one = people.firstOrNull { it.agent == agent }?.copy(readAt = stands) ?: return
        change(one) { one }
        val words = LastWords.of(read)
        if (words == one.words) return
        val comesByItself = one.words == null && (first == null || agent in first) && !isEmptied && !isTooMany && !isWriting && one.gets.canBe && !words.isQuestion
        if (comesByItself && isFull) isOneLeftOut = true
        change(one) {
            // On the last page words can come for the first time. They stand there then, and before them there were none.
            val talk = if (looksOnce && it.words?.text == null) words.talk else it.talk
            when {
                it.words == null -> it.copy(words = words, isTicked = comesByItself && !isFull)
                // What she says now nobody has weighed, also when the person had ticked her with a question before their eyes.
                it.isTicked && words.isQuestion -> it.copy(words = words, isTicked = false, lost = Person.Lost(it.gets, words))
                else -> it.copy(words = words)
            }.copy(talk = talk)
        }
    }

    /** Whoever could not be read is asked for once more. */
    fun readsTheLostAnew() { people = people.map { if (it.words != null && it.words.text == null) it.copy(readAt = null) else it } }

    fun write() { if (ticked.isNotEmpty()) writtenTo = ticked.map(::key).toSet() }
    fun chooseAgain() { writtenTo = null; looksOnce = false }
    fun lookOnce() {
        if (!isWriting) return
        people = people.map { it.copy(talk = it.words?.talk) }
        looksOnce = true
    }
    fun writeAgain() { looksOnce = false }

    companion object {
        /** The computer keeps fifty of one phone in all, so there is room for the talks beside two of these. */
        const val MOST = 20
    }
}
