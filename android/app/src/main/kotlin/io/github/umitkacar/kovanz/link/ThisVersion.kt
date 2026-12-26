package io.github.umitkacar.kovanz.link

import io.github.umitkacar.kovanz.contract.Call

/** A call that this version of the app must not make. It was not signed and has not left the phone. */
class NotInThisVersion(call: Call) : Exception("${call.method} ${call.path}")

/**
 * All that this version may ask a computer: it pairs, reads the agents, their talks and what stood in their terminals, opens a terminal, and
 * does what the page of an agent offers: a message, what became of one that waits there, that one back, a file with it, the answer to a question, a stop, her end, and a file that she gave. It starts an agent. It reads, gives and
 * removes tasks, reads what is not committed in a folder, which commands an agent understands and the two lists that the owner names for this phone, asks what happened since the person looked last, and how the connection is, and lets the
 * open computer bring the phone to another one. The phone may listen whether somebody waits, read for whom the computer sends alerts on, and
 * end that. The two lines look here before anything is signed or sent.
 * A call comes in together with the page that needs it.
 */
internal object ThisVersion {
    private val may = setOf(
        "POST /v2/pair", "GET /v2/agents", "GET /v2/talk", "GET /v2/lines", "GET /v2/terminal",
        "POST /v2/say", "GET /v2/kept", "POST /v2/say/drop", "POST /v2/answer", "POST /v2/stop", "GET /v2/file", "POST /v2/file", "POST /v2/file/forget",
        "GET /v2/given", "POST /v2/given/forget",
        "GET /v2/projects", "GET /v2/tasks", "POST /v2/tasks", "POST /v2/tasks/drop", "POST /v2/tasks/forget",
        "POST /v2/agents/new", "POST /v2/agents/close",
        "GET /v2/check", "GET /v2/happened", "GET /v2/commands",
        "GET /v2/changes", "GET /v2/change", "GET /v2/board", "GET /v2/feed",
        "GET /v2/machines", "POST /v2/machines/introduce",
        "GET /v2/listen", "POST /v2/listen/on", "POST /v2/listen/off",
        "GET /v2/pass", "POST /v2/pass/end",
    )

    fun check(call: Call) { if ("${call.method} ${call.path}" !in may) throw NotInThisVersion(call) }
}
