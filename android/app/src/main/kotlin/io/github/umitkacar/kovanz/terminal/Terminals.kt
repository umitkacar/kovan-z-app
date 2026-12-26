package io.github.umitkacar.kovanz.terminal

import android.content.Context
import io.github.umitkacar.kovanz.contract.AgentId
import kotlinx.coroutines.CoroutineScope

/** What the page of an agent needs for her terminal. [open]: it ends with the scope at the latest. */
class Terminals(
    val habits: TerminalHabits, /** A key of the bar; true for Enter. */ val clicked: (Boolean) -> Unit = {}, /** The person goes from the terminal to the talk, or back. */ val turned: () -> Unit = {},
    val open: (agent: AgentId, scope: CoroutineScope, isShell: Boolean) -> OpenTerminal,
)

/** The same terminal, and [entered] hears each Enter of the person: until then nothing that they typed is said to her. */
internal class HeardTerminal(private val terminal: OpenTerminal, private val entered: () -> Unit) : OpenTerminal by terminal {
    override fun press(key: TerminalKey) {
        terminal.press(key)
        if (key == TerminalKey.ENTER && terminal.takesKeys) entered()
    }
    /** Some keyboards write a line end instead of a press, and ctrl with M is one too. */
    override fun type(text: String, control: Boolean) {
        terminal.type(text, control)
        if (ENTER in TerminalKeys.typed(text, control) && terminal.takesKeys) entered()
    }
    private companion object { const val ENTER = '\r'.code.toByte() }
}

/** The habits, kept on this phone. */
class TerminalStore(context: Context) : TerminalHabits {
    private val kept = context.applicationContext.getSharedPreferences("terminal", Context.MODE_PRIVATE)

    override var letters: Float
        get() = kept.getFloat("letters", TerminalLayout.LETTER)
        set(value) = kept.edit().putFloat("letters", value).apply()
    override var knowsTheFit: Boolean
        get() = kept.getBoolean("fit.known", false)
        set(value) = kept.edit().putBoolean("fit.known", value).apply()
}
