package io.github.umitkacar.kovanz.hive

import androidx.annotation.StringRes
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Worker
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkText.seen

/**
 * How a pane is shown: the one place that turns the computer's state and attention into a word, a colour and a bee
 * (KovanKit's PaneLook.swift). The computer also marks a pane that is down and one that reported done, so the word always
 * follows the state, and [Pane.needsAttention] only adds the dot of something not seen yet.
 */
enum class PaneLook(@param:StringRes val word: Int, val tone: Tone, val bee: Bee) {
    WORKING(R.string.state_working, Tone.HONEY, Bee.BUSY),
    NEEDS_YOU(R.string.state_needs_you, Tone.CORAL, Bee.CALLING),
    DONE(R.string.state_done, Tone.LEAF, Bee.LANDED),
    STANDBY(R.string.state_standby, Tone.WAX, Bee.RESTING),
    BACKGROUND(R.string.state_background, Tone.WAX, Bee.RESTING),
    DOWN(R.string.state_down, Tone.DIM, Bee.NONE),
    UNKNOWN(R.string.state_unknown, Tone.GRAY, Bee.NONE);

    enum class Tone { HONEY, CORAL, LEAF, WAX, DIM, GRAY }
    enum class Bee { BUSY, CALLING, RESTING, LANDED, NONE }
}

val Pane.look: PaneLook get() = when (state) {
    Pane.State.WORKING -> PaneLook.WORKING
    Pane.State.BLOCKED -> PaneLook.NEEDS_YOU
    Pane.State.DONE -> PaneLook.DONE
    Pane.State.IDLE -> if (isBackground) PaneLook.BACKGROUND else PaneLook.STANDBY
    Pane.State.DOWN -> PaneLook.DOWN
    Pane.State.UNKNOWN -> PaneLook.UNKNOWN
}

val Pane.isUnseen: Boolean get() = needsAttention && state != Pane.State.BLOCKED && state != Pane.State.DOWN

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

/** Which of the four workers she is, by her own name: a label gains an id when a second pane is called the same, and she must not change for that. */
val Pane.worker: Worker get() = Worker.of(ownName)

val Pane.isAgent: Boolean get() = !agent.isNullOrEmpty()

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
