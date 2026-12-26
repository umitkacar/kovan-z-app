package io.github.umitkacar.kovanz.hive

import androidx.annotation.StringRes
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Worker
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkText.seen
import java.text.Normalizer

/**
 * How a pane is shown: the one place that turns the computer's state and attention into a word, a colour and a bee
 * (KovanKit's PaneLook.swift). The computer also marks a pane that is down and one that reported done, so the word always
 * follows the state, and [Pane.needsAttention] only adds the dot of something not seen yet.
 */
enum class PaneLook(@param:StringRes val word: Int, val tone: Tone, val bee: Bee) {
    WORKING(R.string.state_working, Tone.HONEY, Bee.BUSY),
    NEEDS_YOU(R.string.state_needs_you, Tone.CORAL, Bee.CALLING),
    /** Her turn has ended in an error, and she waits like one who asks. */
    FAILED(R.string.state_turn_failed, Tone.CORAL, Bee.CALLING),
    DONE(R.string.state_done, Tone.LEAF, Bee.LANDED),
    STANDBY(R.string.state_standby, Tone.WAX, Bee.RESTING),
    BACKGROUND(R.string.state_background, Tone.WAX, Bee.RESTING),
    DOWN(R.string.state_down, Tone.DIM, Bee.NONE),
    UNKNOWN(R.string.state_unknown, Tone.GRAY, Bee.NONE);

    /** Whoever waits for the person says it in a cell of the comb with at most 9 letters. */
    @get:StringRes val wordInCell: Int get() = when (this) {
        NEEDS_YOU -> R.string.cell_needs_you
        FAILED -> R.string.cell_turn_failed
        else -> word
    }

    enum class Tone { HONEY, CORAL, LEAF, WAX, DIM, GRAY }
    enum class Bee { BUSY, CALLING, RESTING, LANDED, NONE }
}

val Pane.look: PaneLook get() = when (state) {
    Pane.State.WORKING -> PaneLook.WORKING
    Pane.State.BLOCKED -> PaneLook.NEEDS_YOU
    Pane.State.DONE -> PaneLook.DONE
    Pane.State.IDLE -> if (isBackground) PaneLook.BACKGROUND else PaneLook.STANDBY
    Pane.State.DOWN -> PaneLook.DOWN
    Pane.State.UNKNOWN -> if (hasFailed) PaneLook.FAILED else PaneLook.UNKNOWN
}

val Pane.isUnseen: Boolean get() = needsAttention && state != Pane.State.BLOCKED && state != Pane.State.DOWN && !hasFailed

private val Pane.hasAutomaticName get() = name == id || name.endsWith(" $id")

/** A window is called by its index and its name: the name alone. */
private fun windowTitle(window: String): String {
    val index = window.substringBefore(' ', "")
    return (if (index.isNotEmpty() && index.all { it in '0'..'9' }) window.drop(index.length) else window).trim()
}

/**
 * What this pane is called by itself. Without a name from a person the computer calls it "COMMAND %N", which says little
 * when every pane runs the same agent. Such a pane takes the name of its window.
 */
val Pane.ownName: String get() = if (hasAutomaticName) windowTitle(window.orEmpty()).ifEmpty { name } else name

/**
 * The name over her in the hive (SessionGroup.heading of the iPhone app). Whoever is begun from a phone gets a session named after the
 * folder in plain letters alone, and a window with the folder's own: "kovan-Bah-e" and "Bahçe". The second one is for
 * people. It counts only when it is the same name, so that no window can put another one over a session.
 */
val Session.heading: String get() {
    val folder = windowTitle(panes.singleOrNull()?.window.orEmpty())
    if (!name.startsWith(BEGUN)) return name
    val own = name.removePrefix(BEGUN)
    // The second one in the same folder has "-2" behind both.
    val number = another.find(own)?.value?.takeIf(folder::endsWith)
    return if (isOf(folder, own) || number != null && isOf(folder.removeSuffix(number), own.removeSuffix(number))) folder else name
}

private const val BEGUN = "kovan-"
private val another = Regex("-[0-9]+$")
private val notPlain = Regex("[^A-Za-z0-9_-]+")

/** Both are cut at 30 signs. Where letters fall away the name of the session goes further than that of the window. */
private fun isOf(folder: String, session: String): Boolean {
    if (folder.isEmpty()) return false
    // As the computer makes it (tasks.py, _launch).
    val plain = Normalizer.normalize(folder, Normalizer.Form.NFC).replace(notPlain, "-").trim('-').take(30)
    return session == plain.ifEmpty { "task" } || plain.isNotEmpty() && folder.codePointCount(0, folder.length) == 30 && session.startsWith(plain)
}

/** Which of the four workers she is, by her own name: a label gains an id when a second pane is called the same, and she must not change for that. */
val Pane.worker: Worker get() = Worker.of(ownName)

val Pane.isAgent: Boolean get() = !agent.isNullOrEmpty()

/** She waits for the person: she asks, or her last turn has failed. The one rule for the hive, the queen, the home screen and the other computers. */
val Pane.waits: Boolean get() = isAgent && (state == Pane.State.BLOCKED || hasFailed)

/**
 * The name to show for each pane id. The id is added when two panes of the session would read the same, also when a person
 * called two the same. An agent can name her own window, so names count as they look on the screen, without signs that nobody sees.
 */
val Session.labels: Map<String, String> get() {
    fun isTaken(pane: Pane) = pane.hasAutomaticName && pane.ownName != pane.name
    fun name(pane: Pane) = seen(pane.ownName).ifEmpty { seen(pane.id) }
    val uses = panes.groupingBy(::name).eachCount()
    val given = panes.filterNot(::isTaken).groupingBy(::name).eachCount()
    val labels = panes.reversed().associateTo(mutableMapOf()) { pane ->
        val isShared = ((if (isTaken(pane)) uses else given)[name(pane)] ?: 0) > 1
        pane.id to if (isShared) "${name(pane)} ${seen(pane.id)}" else name(pane)
    }
    // Somebody can also be called like a finished label. Each round gives an id to all that are still alike, so this ends.
    repeat(labels.size) {
        val alike = labels.entries.groupBy({ it.value }, { it.key }).values.filter { it.size > 1 }.flatten()
        for (id in alike) labels[id] = "${labels[id]} ${seen(id)}"
    }
    return labels
}
