package io.github.umitkacar.kovanz.link

import org.junit.Assert.assertEquals
import org.junit.Test

/** The whole list, word for word. Whoever lets the app ask a computer for one thing more has to write it here too. */
class ThisVersionTest {
    @Test fun thisIsAllThatTheAppMayAsk() {
        val may = ThisVersion::class.java.getDeclaredField("may").apply { isAccessible = true }.get(ThisVersion) as Set<*>
        assertEquals(
            """
            GET /v2/agents
            GET /v2/board
            GET /v2/change
            GET /v2/changes
            GET /v2/check
            GET /v2/commands
            GET /v2/feed
            GET /v2/file
            GET /v2/given
            GET /v2/happened
            GET /v2/kept
            GET /v2/lines
            GET /v2/listen
            GET /v2/machines
            GET /v2/pass
            GET /v2/projects
            GET /v2/talk
            GET /v2/tasks
            GET /v2/terminal
            POST /v2/agents/close
            POST /v2/agents/new
            POST /v2/answer
            POST /v2/file
            POST /v2/file/forget
            POST /v2/given/forget
            POST /v2/listen/off
            POST /v2/listen/on
            POST /v2/machines/introduce
            POST /v2/pair
            POST /v2/pass/end
            POST /v2/say
            POST /v2/say/drop
            POST /v2/stop
            POST /v2/tasks
            POST /v2/tasks/drop
            POST /v2/tasks/forget
            """.trimIndent(),
            may.map { "$it" }.sorted().joinToString("\n"),
        )
    }
}
