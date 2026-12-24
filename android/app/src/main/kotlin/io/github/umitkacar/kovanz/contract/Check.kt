package io.github.umitkacar.kovanz.contract

/** What the computer says about one thing that a phone needs. */
data class ComputerCheck(val subject: Subject, val state: State) {
    enum class Subject { KOVAN, CLAUDE, QUESTIONS, WIFI, TAILSCALE }
    /** [UNKNOWN] also stands for a word that this app does not know: never taken for good. */
    enum class State { OK, OFF, OLD, UNUSED, UNKNOWN }

    companion object {
        /** The answer to `GET /v2/check`, one for each [Subject]. What the computer leaves out is not known, and what only it knows has no words here. */
        fun all(reply: Reply): List<ComputerCheck> {
            val said = reply.data.needList("checks")
            return Subject.entries.map { subject -> ComputerCheck(subject, said.firstOrNull { word<Subject>(it.text("id")) == subject }?.let { word<State>(it.text("state")) } ?: State.UNKNOWN) }
        }

        /** KOVAN's own version, for a person who asks for help. */
        fun kovan(reply: Reply): String? = reply.data.text("kovan_version")?.take(120)?.let(TalkText::seen)?.ifEmpty { null }
    }
}
