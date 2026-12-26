package io.github.umitkacar.kovanz.sample

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.objects
import io.github.umitkacar.kovanz.link.Answer
import io.github.umitkacar.kovanz.link.ComputerWays
import java.net.URLDecoder
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * The sample hive in the place of a computer (SampleSource of the iPhone app): it answers the calls of the contract, so every page of
 * the real app runs on it. It keeps the rules of a real one: nothing is typed over a question or into work, and the same message is
 * never taken twice. Everything follows from what the visitor did and what time it is; nothing leaves the phone, and nothing is kept.
 */
class SampleComputer(private val script: SampleScript, private val language: String, private val nowMs: () -> Long) {
    private class Said(val id: String, val text: String, val atMs: Long)
    private class Visit {
        val said = mutableListOf<Said>()
        var answer: Pair<SampleScript.Choice, Long>? = null
        /** The turns that the visitor stopped. */
        val stopped = mutableSetOf<String>()
        /** When her terminal was opened first. */
        var openedMs: Long? = null
        /** The line in her terminal that nobody has sent yet. */
        var line = ByteArray(0)
    }
    /** Somebody whom the visitor has started, by the page for a new agent or with a task. */
    private class Begun(val name: String, val atMs: Long)
    private class Given(val id: String, val project: String, val text: String, val agent: String, val atMs: Long)

    private val startMs = nowMs()
    private val agents = script.agents.toMutableList()
    /** Those the visitor has ended, and when. Their places stay empty, so that nobody else gets their names. */
    private val gone = mutableMapOf<String, Long>()
    private val begun = mutableMapOf<String, Begun>()
    private val tasks = mutableListOf<Given>()
    private val visits = mutableMapOf<String, Visit>()
    /** Of all agents: what became of a message, an answer or an end does not change when its agent is gone. */
    private val results = mutableMapOf<String, String>()
    /** Files that the visitor has taken out of a talk. */
    private val takenOut = mutableSetOf<String>()

    fun ask(call: Call): Reply = load(call).reply

    /** One call at a time, as they come. */
    @Synchronized fun load(call: Call): Answer {
        val asked by lazy { if (call.method == "GET") query(call.query) else JSONObject(String(call.body)) }
        val now = nowMs()
        return when (call.method + " " + call.path) {
            "GET /v2/agents" -> data(now, JSONObject().put("sessions", JSONArray().put(session(now))).put("inbox", inbox(now)))
            "GET /v2/talk" -> talk(asked, now)
            "POST /v2/say" -> once(asked) { agent -> say(agent, asked.getString("text"), asked.getString("id"), now) }
            "POST /v2/answer" -> once(asked) { agent -> answer(agent, asked, now) }
            "POST /v2/stop" -> stop(asked, now)
            "GET /v2/given" -> agents.flatMap(::gifts).firstOrNull { (card, _) -> card.getString("id") == asked.getString("id") }?.let { (_, bytes) -> Answer(200, bytes) } ?: no(404, "not_found")
            "POST /v2/given/forget" -> { takenOut += asked.getString("id"); done("forgotten") }
            "GET /v2/projects" -> data(now, JSONObject().put("projects", JSONArray(script.projects.map(::project))))
            "POST /v2/agents/new" -> begin(asked, now)
            "POST /v2/agents/close" -> once(asked) { agent -> close(agent, asked.getString("moment"), now) }
            "GET /v2/tasks" -> data(now, JSONObject().put("tasks", JSONArray(tasks.asReversed().map { task(it, now) })))
            "POST /v2/tasks" -> give(asked, now)
            // Somebody begins each task at once, so none can be taken back.
            "POST /v2/tasks/drop" -> no(409, "begun")
            "POST /v2/tasks/forget" -> forget(asked.getString("id"), now)
            "GET /v2/happened" -> data(now, happened(asked.optString("after").removePrefix(PLACE).toLongOrNull(), now))
            "GET /v2/changes" -> changes(asked) { data(now, it.list) }
            "GET /v2/change" -> changes(asked) { prepared -> prepared.files[asked.getString("id")]?.let { data(now, it) } ?: no(409, "no_change") }
            // As an older computer says it: it takes no files, keeps no old lines, and brings nobody to another one.
            else -> no(404, "not_found")
        }
    }

    private fun query(text: String) = JSONObject().also { all -> if (text.isNotEmpty()) for (one in text.split('&')) all.put(one.substringBefore('='), URLDecoder.decode(one.substringAfter('='), "UTF-8")) }
    private fun body(status: Int, words: JSONObject) = Answer(status, words.put("version", 2).toString().toByteArray())
    private fun data(now: Long, data: JSONObject) = body(200, JSONObject().put("captured_ms", now).put("data", data))
    private fun done(result: String) = body(200, JSONObject().put("result", result))
    private fun no(status: Int, error: String, why: String? = null) = body(status, JSONObject().put("error", error).apply { if (why != null) put("why", why) })

    /** What was done under this id is not done again; what was refused may be tried once more. */
    private fun once(asked: JSONObject, act: (SampleScript.Agent) -> Answer): Answer {
        val id = asked.getString("id")
        results[id]?.let { return done(it) }
        val answer = act(agent(asked) ?: return no(409, "agent_ended"))
        if (answer.status == 200) results[id] = JSONObject(String(answer.bytes)).getString("result")
        return answer
    }

    // Who is there

    private fun agent(asked: JSONObject) = agent(AgentId(asked.getString("pin"), asked.getString("process")))
    private fun agent(id: AgentId): SampleScript.Agent? = if (id.process != PROCESS) null else agents.firstOrNull { pin(it.name) == id.pin && it.name !in gone }
    private fun visit(agent: SampleScript.Agent) = visits.getOrPut(agent.name, ::Visit)

    /** The outcome that is running or over: the answer to her question, or the end of her work. */
    private class Course(val outcome: SampleScript.Outcome, val beginsMs: Long, val endsMs: Long)
    private fun course(agent: SampleScript.Agent): Course? =
        visit(agent).answer?.let { (choice, at) -> Course(choice.outcome, at, at + THINKING_MS) } ?: agent.finishes?.let { (startMs + it.afterMs).let { end -> Course(it, end, end) } }

    /** The name of what she does or did last: a message, an answer, or the work she began with. */
    private fun lastTurn(agent: SampleScript.Agent) = visit(agent).run { said.lastOrNull()?.let { "said.${it.id}" } ?: if (answer == null) "work" else "answer" }

    private fun state(agent: SampleScript.Agent, now: Long): Pair<Pane.State, String> {
        val last = visit(agent).said.lastOrNull()
        if (lastTurn(agent) in visit(agent).stopped) return Pane.State.IDLE to (last?.text ?: agent.task[language])
        if (last != null) return (if (now < last.atMs + THINKING_MS) Pane.State.WORKING else Pane.State.DONE) to last.text
        val course = course(agent)?.takeIf { now >= it.beginsMs } ?: return agent.state to agent.task[language]
        return if (now < course.endsMs) Pane.State.WORKING to agent.task[language] else course.outcome.state to course.outcome.task[language]
    }

    private fun turn(agent: SampleScript.Agent, now: Long) = lastTurn(agent).takeIf { state(agent, now).first == Pane.State.WORKING }
    private fun moment(agent: SampleScript.Agent, now: Long) = "${state(agent, now).first.wire}.${lastTurn(agent)}"
    private fun question(agent: SampleScript.Agent) = agent.question?.takeIf { visit(agent).answer == null }
    private fun there() = agents.withIndex().filter { it.value.name !in gone }

    private fun session(now: Long) = JSONObject().put("session", script.computer[language]).put("id", script.session)
        .put("panes", JSONArray(there().map { (i, agent) -> pane(agent, "%${i + 1}", now) }))

    private fun pane(agent: SampleScript.Agent, id: String, now: Long): JSONObject {
        val (state, task) = state(agent, now)
        val reach = JSONObject().put("pin", pin(agent.name)).put("process", PROCESS).put("talk", true).put("closes", closes(agent)).put("moment", moment(agent, now))
            .put("turn", turn(agent, now)).put("done_ms", if (state == Pane.State.DONE) lastMs(agent, now) else null)
            .put("folder", script.projects.firstOrNull { agent.name.startsWith(it.name) }?.place)
            .put("question", question(agent)?.let { question ->
                JSONObject().put("hash", hash(agent)).put("title", question.title[language]).put("command", question.command).put("command_cut", false).put("command_altered", false).put("answerable", true)
                    .put("choices", JSONArray(question.choices.map { JSONObject().put("n", it.n).put("label", it.label[language]).put("role", it.role) }))
            })
        return JSONObject().put("id", id).put("name", agent.name).put("window", agent.name).put("agent", if (agent.program == CLAUDE) "claude" else "codex").put("state", state.wire)
            .put("attention", state == Pane.State.BLOCKED).put("task", task).put("reach", reach)
    }

    private fun inbox(now: Long): JSONObject {
        val items = there().mapNotNull { (i, agent) ->
            val (state, task) = state(agent, now)
            if (state != Pane.State.BLOCKED && state != Pane.State.DONE) return@mapNotNull null
            JSONObject().put("kind", "pane").put("state", state.wire).put("session", script.computer[language]).put("id", "%${i + 1}").put("name", agent.name).put("task", task)
                .put("age_ms", now - lastMs(agent, now))
        }
        return JSONObject().put("items", JSONArray(items)).put("complete", true).put("errors", JSONArray())
    }

    // Her talk

    private fun talk(asked: JSONObject, now: Long): Answer {
        val agent = agent(asked) ?: return no(409, "agent_ended")
        val all = items(agent, now)
        val after = asked.optString("after")
        val before = asked.optString("before")
        val place = all.indexOfFirst { it.getString("id") == after.ifEmpty { before } }
        if (place < 0 && (after + before).isNotEmpty()) return no(409, "changed")
        val part = if (after.isNotEmpty()) all.drop(place + 1) else if (before.isNotEmpty()) all.take(place) else all
        return data(now, JSONObject().put("source", pin(agent.name)).put("cursor", part.lastOrNull()?.getString("id") ?: after).put("items", JSONArray(part)).put("more", false)
            .put("doing", doing(agent, now)).put("given", JSONArray(gifts(agent).map { it.first })))
    }

    /** Already in order: a message goes only when nothing else is running. */
    private fun items(agent: SampleScript.Agent, now: Long): List<JSONObject> {
        val visit = visit(agent)
        val first = agent.talk.mapIndexed { i, line -> item(line, "${pin(agent.name)}.$i", startMs - line.agoMs) }
        val then = course(agent)?.takeIf { (if (visit.answer == null) "work" else "answer") !in visit.stopped }?.let { course ->
            course.outcome.talk.mapIndexed { i, line -> item(line, "${pin(agent.name)}.then.$i", course.endsMs) }
        }.orEmpty()
        val written = visit.said.flatMap { said ->
            listOfNotNull(
                item("${pin(agent.name)}.me.${said.id}", said.atMs, true).put("text", said.text).put("said", said.id),
                if ("said.${said.id}" in visit.stopped) null else item("${pin(agent.name)}.re.${said.id}", said.atMs + THINKING_MS, false).put("text", agent.reply[language]),
            )
        }
        return (first + then + written).filter { it.getLong("at_ms") <= now }
    }
    private fun lastMs(agent: SampleScript.Agent, now: Long) = items(agent, now).lastOrNull()?.getLong("at_ms") ?: startMs

    private fun item(id: String, atMs: Long, isMine: Boolean) = JSONObject().put("id", id).put("at_ms", atMs).put("who", if (isMine) "me" else "agent")
    private fun item(line: SampleScript.Line, id: String, atMs: Long) = item(id, atMs, line.isMine).put("text", line.text?.get(language)).put("work", line.work?.let { work(it, ok = true) })
    private fun work(work: SampleScript.Work, ok: Boolean?) = JSONObject().put("read", work.read).put("edited", work.edited).put("ran", work.ran).put("other", work.other).put("failed", 0).put("refused", 0)
        .put("steps", JSONArray(work.steps.map { JSONObject().put("tool", it.tool).put("title", it.title[language]).put("ok", ok) }))
    /** The work that her script will finish. */
    private fun doing(agent: SampleScript.Agent, now: Long) = agent.finishes?.takeIf { turn(agent, now) == "work" }?.talk?.firstNotNullOfOrNull { it.work }?.let { work(it, ok = null) }

    /** What she has given, named as a computer names it: the same at every reading. */
    private fun gifts(agent: SampleScript.Agent) = agent.gives.mapIndexed { i, gift ->
        val bytes = gift.text[language].toByteArray()
        JSONObject().put("id", ComputerWays.digest("${agent.name}.$i".toByteArray()).take(32)).put("name", gift.name[language]).put("kind", "text").put("size", bytes.size)
            .put("sha256", ComputerWays.digest(bytes)).put("at_ms", startMs - gift.agoMs) to bytes
    }.filter { (card, _) -> card.getString("id") !in takenOut }

    // What the visitor does

    private fun say(agent: SampleScript.Agent, text: String, id: String, now: Long): Answer {
        // A line break is part of a message; any other control character would be a key.
        if (!isMessage(text)) return no(400, "bad_text")
        when (state(agent, now).first) {
            Pane.State.BLOCKED -> return no(409, "not_ready", "question")
            Pane.State.WORKING -> return no(409, "not_ready", "working")
            else -> if (visit(agent).line.isNotEmpty()) return no(409, "not_ready", "draft")
        }
        visit(agent).said += Said(id, text, now)
        return done("sent")
    }
    private fun isMessage(text: String) = text.toByteArray().size <= LONGEST && text.none { it.isISOControl() && it != '\n' && it != '\t' }

    private fun answer(agent: SampleScript.Agent, asked: JSONObject, now: Long): Answer {
        val question = question(agent)?.takeIf { hash(agent) == asked.getString("hash") } ?: return no(409, "question_changed")
        val choice = question.choices.firstOrNull { it.n == asked.getInt("n") } ?: return no(400, "bad_request")
        visit(agent).answer = choice to now
        return done("sent")
    }

    /** By the turn and not by the id: a turn is over only once. */
    private fun stop(asked: JSONObject, now: Long): Answer {
        val agent = agent(asked) ?: return no(409, "agent_ended")
        val turn = asked.getString("turn")
        if (turn !in visit(agent).stopped && turn(agent, now) != turn) return no(409, "not_ready", "over")
        visit(agent).stopped += turn
        return done("stopped")
    }

    private fun project(folder: SampleScript.Folder) = JSONObject().put("id", folder.name).put("name", folder.name).put("where", folder.place).put("asks", folder.asks)
        .put("agents", begun.values.count { it.name.startsWith(folder.name) && it.name !in gone }).put("last_ms", begun.values.filter { it.name.startsWith(folder.name) }.maxOfOrNull { it.atMs })

    private fun begin(asked: JSONObject, now: Long): Answer {
        val id = asked.getString("id")
        val name = begun[id]?.name ?: asked.getString("project").let { project ->
            refusal(project)?.let { return it }
            starts(project, id, now)
        }
        return body(200, JSONObject().put("agent", if (name in gone) JSONObject.NULL else her(name)))
    }
    private fun refusal(project: String) = when {
        script.projects.none { it.name == project } -> no(409, "no_project")
        begun.values.count { it.name !in gone } >= MOST -> no(409, "too_many")
        else -> null
    }
    private fun starts(project: String, id: String, now: Long): String {
        val same = begun.values.count { it.name == project || it.name.startsWith("$project-") }
        val name = if (same == 0) project else "$project-${same + 1}"
        agents += script.newcomer.copy(name = name)
        begun[id] = Begun(name, now)
        return name
    }
    private fun her(name: String) = JSONObject().put("name", name).put("pin", pin(name)).put("process", PROCESS)

    private fun close(agent: SampleScript.Agent, seen: String, now: Long): Answer {
        if (!closes(agent)) return no(409, "refused")
        if (moment(agent, now) != seen) return no(409, "not_ready", "over")
        if (visit(agent).line.isNotEmpty()) return no(409, "not_ready", "draft")
        gone[agent.name] = now
        return done("closed")
    }
    private fun closes(agent: SampleScript.Agent) = agent.program == CLAUDE

    /** Somebody new begins it at once and answers as she answers everything. */
    private fun give(asked: JSONObject, now: Long): Answer {
        val id = asked.getString("id")
        val known = tasks.firstOrNull { it.id == id }
        if (known == null) {
            val project = asked.getString("project")
            val text = asked.getString("text")
            if (!isMessage(text)) return no(400, "bad_text")
            refusal(project)?.let { return it }
            val name = starts(project, id, now)
            visit(agents.last()).said += Said(id, text, now)
            tasks += Given(id, project, text, name, now)
        }
        return body(200, JSONObject().put("task", task(known ?: tasks.last(), now)))
    }

    /** Read from what she really does, as a computer reads it. */
    private fun task(task: Given, now: Long): JSONObject {
        val endsMs = task.atMs + THINKING_MS
        val isStopped = "said.${task.id}" in visits.getValue(task.agent).stopped
        val goneMs = gone[task.agent]?.takeIf { it < endsMs && !isStopped }
        val state = if (goneMs != null) "unknown" else if (isStopped || now >= endsMs) "done" else "working"
        return JSONObject().put("id", task.id).put("project", task.project).put("text", task.text).put("state", state).put("why", if (goneMs != null) "ended" else null)
            .put("agent", her(task.agent)).put("made_ms", task.atMs).put("since_ms", goneMs ?: if (state == "done" && !isStopped) endsMs else task.atMs)
            .put("result", if (state == "done" && !isStopped) script.newcomer.reply[language] else null).put("result_cut", false)
    }
    private fun forget(id: String, now: Long): Answer {
        val task = tasks.firstOrNull { it.id == id } ?: return no(404, "not_found")
        if (task(task, now).getString("state") == "working") return no(409, "open")
        tasks -= task
        return done("forgotten")
    }

    /** Who began, asked, finished or was closed since [after], from the talks and from this visit. As with a real computer, only Claude Code tells it. */
    private fun happened(after: Long?, now: Long): JSONObject {
        val since = after ?: (now - DAY_MS)
        val rows = agents.filter { it.program == CLAUDE }.mapNotNull { agent ->
            fun news(atMs: Long?) = atMs?.takeIf { it > since }
            val state = state(agent, gone[agent.name] ?: now).first
            val lastMs = lastMs(agent, gone[agent.name] ?: now)
            val finished = news(lastMs.takeIf { state == Pane.State.DONE })
            val asked = news(lastMs.takeIf { state == Pane.State.BLOCKED })
            val began = news(begun.values.firstOrNull { it.name == agent.name }?.atMs)
            val ended = news(gone[agent.name])
            val latest = listOfNotNull(finished, asked, began, ended).maxOrNull() ?: return@mapNotNull null
            latest to her(agent.name).put("finished", if (finished == null) 0 else 1).put("finished_ms", finished).put("asked", if (asked == null) 0 else 1).put("asked_ms", asked).put("began_ms", began).put("ended_ms", ended)
        }
        return JSONObject().put("agents", JSONArray(rows.sortedByDescending { it.first }.map { it.second })).put("cursor", "$PLACE$now").put("since_ms", since).put("complete", true).put("more", false)
    }

    private fun changes(asked: JSONObject, tell: (SampleScript.Prepared) -> Answer): Answer {
        val agent = agent(asked) ?: return no(409, "agent_ended")
        return tell(script.changes[agent.name] ?: return no(409, "no_repository"))
    }

    // Her terminal

    /** What stands in it now. Null: she is gone. */
    @Synchronized fun frame(id: AgentId): SampleFrame? {
        val agent = agent(id) ?: return null
        val now = nowMs()
        val visit = visit(agent)
        val openedMs = visit.openedMs ?: now.also { visit.openedMs = it }
        // What she printed by herself comes before everything that followed: once something did, it is complete.
        val isOver = visit.said.isNotEmpty() || course(agent)?.let { now >= it.beginsMs } == true
        val own = SampleTerminal(agent.terminal, language, script.spins[language], script.counts[language]).at(if (isOver) Long.MAX_VALUE else now - openedMs)
        val clear = SampleFrame.CLEAR_LINE
        val answered = visit.answer?.let { (choice, _) -> "$clear\u001b[2m> ${choice.label[language]}\u001b[0m\r\n" }.orEmpty()
        // What was said before the visit is in her talk, and not on this screen.
        val since = items(agent, now).drop(agent.talk.size).joinToString("") { item ->
            val text = item.optString("text").replace("\t", "    ").replace("\n", "\r\n")
            val steps = item.optJSONObject("work")?.getJSONArray("steps")?.objects()
            if (steps != null) steps.joinToString("") { "$clear● \u001b[1m${it.getString("tool")}\u001b[0m(${it.getString("title")})\r\n" }
            else if (item.getString("who") == "me") "$clear\u001b[2m> $text\u001b[0m\r\n" else "$clear● $text\r\n"
        }
        val moving = if (visit.line.isNotEmpty()) "$clear> ${String(visit.line)}" else if (isOver) "" else own.moving
        return SampleFrame(own.printed + answered + since, moving)
    }

    /** Keys of the visitor. A number answers her question; a line with Enter is a message. */
    @Synchronized fun type(id: AgentId, bytes: ByteArray) {
        val agent = agent(id) ?: return
        // Arrows, and what the terminal answers by itself.
        if (bytes.size > 1 && bytes[0] == ESC) return
        val visit = visit(agent)
        for (byte in bytes) {
            val question = question(agent)
            if (question != null) {
                val n = when (byte) { ENTER -> 1; ESC -> question.choices.last { it.role == "deny" }.n; else -> byte - '0'.code }
                question.choices.firstOrNull { it.n == n }?.let { visit.answer = it to nowMs() }
                return // the rest of a paste was not meant for what comes next
            }
            when {
                byte == ENTER -> if (visit.line.isNotEmpty()) sends(agent, visit)
                byte == DELETE -> visit.line = withoutTheLastLetter(visit.line)
                // One byte of a letter beyond ASCII is negative here.
                (byte < 0 || byte >= 0x20) && visit.line.size < LONGEST_LINE -> visit.line += byte
            }
        }
    }

    /** She works: then the line stays where it is, as in a real terminal. */
    private fun sends(agent: SampleScript.Agent, visit: Visit) {
        val line = visit.line
        visit.line = ByteArray(0)
        if (say(agent, String(line), UUID.randomUUID().toString(), nowMs()).status != 200) visit.line = line
    }

    private fun withoutTheLastLetter(line: ByteArray): ByteArray {
        val from = line.indexOfLast { it.toInt() and 0xC0 != 0x80 }
        return line.copyOf(maxOf(from, 0))
    }

    private fun hash(agent: SampleScript.Agent) = pin(agent.name) + ".question"

    companion object {
        /** So long she works on what the visitor says. */
        const val THINKING_MS = 3_000L
        /** So many whom a visitor has started run at once, as at a real computer. */
        const val MOST = 8
        private const val PROCESS = "sample.1"
        private const val CLAUDE = "Claude Code"
        private const val PLACE = "sample-"
        private const val LONGEST = 16_384
        private const val LONGEST_LINE = 4_096
        private const val DAY_MS = 86_400_000L
        private const val ENTER: Byte = 0x0D
        private const val ESC: Byte = 0x1B
        private const val DELETE: Byte = 0x7F

        /** The phone keeps it with a draft, and no file of the phone says who somebody is. */
        private fun pin(name: String) = "sample." + ComputerWays.digest(name.toByteArray()).take(16)
        /** An agent of the sample, by her name. */
        fun agent(name: String) = AgentId(pin(name), PROCESS)
        private val Pane.State.wire get() = name.lowercase(java.util.Locale.ROOT)
    }
}
