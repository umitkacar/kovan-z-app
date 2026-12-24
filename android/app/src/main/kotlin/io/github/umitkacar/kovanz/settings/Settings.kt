package io.github.umitkacar.kovanz.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.joy.Owner

enum class Appearance(val key: String) {
    PHONE("phone"), DAY("day"), NIGHT("night");

    companion object { fun of(key: String?) = entries.find { it.key == key } ?: PHONE }
}

/** What the person chose here beside the sounds. */
data class Chosen(
    /** The app asks who it is when it opens. Off until the person says yes: once after a pairing that may type, or in Settings. */
    val hasDoor: Boolean = false,
    /** The bees dance for finished work. */
    val dances: Boolean = true,
    val appearance: Appearance = Appearance.PHONE,
)

/** What a touch in Settings does. One for the whole process: the door, the dance and the colours read it. */
class Settings(first: Chosen, private val keep: (Chosen) -> Unit) {
    var chosen by mutableStateOf(first); private set
    /** Counts the questions to the owner. Only the answer to the newest one counts. */
    private var question = 0

    private fun choose(next: Chosen) { chosen = next; keep(next) }

    /**
     * Only the owner takes the door away; anybody may put it there. An answer may never come, when the page was made anew under the
     * question: so each touch asks anew, and the switch is never dead.
     */
    fun door(isWanted: Boolean, owner: Owner) {
        val mine = ++question
        if (isWanted) return choose(chosen.copy(hasDoor = true))
        owner.ask { isOwner -> if (isOwner && mine == question) choose(chosen.copy(hasDoor = false)) }
    }

    /** Whoever switches the dance on sees it once. */
    fun dance(isOn: Boolean, rehearse: () -> Unit) {
        choose(chosen.copy(dances = isOn))
        if (isOn) rehearse()
    }

    fun appearance(next: Appearance) = choose(chosen.copy(appearance = next))
}
