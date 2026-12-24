package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.AgentState
import io.github.umitkacar.kovanz.SampleAnswer
import io.github.umitkacar.kovanz.SampleHive
import io.github.umitkacar.kovanz.SampleText
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.Work
import io.github.umitkacar.kovanz.contract.word
import io.github.umitkacar.kovanz.link.ComputerWays
import org.json.JSONArray
import org.json.JSONObject

/** What was said in the sample hive, as a computer would tell it: the same file and the same rules as SampleSource of the iPhone app. */
class SampleTalks private constructor(private val talks: Map<String, Talk>) {
    private class Line(val agoSeconds: Long, val who: TalkItem.Who, val text: SampleText?, val work: SampleWork?)
    private class SampleWork(val read: Int, val edited: Int, val ran: Int, val other: Int, val steps: List<Pair<String, SampleText>>) {
        fun told(language: String, ok: Boolean?) = Work(read, edited, ran, other, failed = 0, steps.map { (tool, title) -> Work.Step(tool, title[language], ok) })
    }
    private class Gift(val agoSeconds: Long, val name: SampleText, val text: SampleText)
    private class Talk(val works: Boolean, val lines: List<Line>, val gives: List<Gift>, val endsAfterSeconds: Long?, val end: List<Line>, val asked: Asked?, val outcomes: Map<Int, List<Line>>)
    private class Asked(val title: SampleText, val command: String, val choices: List<Triple<Int, Question.Role, SampleText>>)

    /** The whole talk with [name] so many seconds after [startMs]. Null: she is not in the sample. */
    fun page(name: String, language: String, startMs: Long, seconds: Long, answers: List<SampleAnswer> = emptyList()): TalkPage? {
        val talk = talks[name] ?: return null
        fun item(line: Line, id: String, atMs: Long) = TalkItem(id, atMs, line.who, line.text?.get(language), isCut = false, line.work?.told(language, ok = true), said = null)
        val answer = answers.firstOrNull { it.name == name && it.n in talk.outcomes }
        val ends = if (answer != null) answer.atSeconds + SampleHive.THINKING_SECONDS else talk.endsAfterSeconds
        val end = if (answer != null) talk.outcomes.getValue(answer.n) else talk.end
        val isOver = ends != null && seconds >= ends
        val items = talk.lines.mapIndexed { i, line -> item(line, "$name.$i", startMs - line.agoSeconds * 1000) } +
            if (isOver) end.mapIndexed { i, line -> item(line, "$name.then.$i", startMs + ends * 1000) } else emptyList()
        // The work that her script will finish.
        val doing = if (talk.works && !isOver) talk.end.firstNotNullOfOrNull { it.work }?.told(language, ok = null) else null
        return TalkPage(name, items.lastOrNull()?.id.orEmpty(), items, hasMore = false, doing, gifts(name, language, startMs).map { it.first })
    }

    /** What she has given, named as a computer names it: the same at every reading. */
    private fun gifts(name: String, language: String, startMs: Long): List<Pair<GivenFile, ByteArray>> = talks[name]?.gives.orEmpty().mapIndexed { i, gift ->
        val bytes = gift.text[language].toByteArray()
        GivenFile(ComputerWays.digest("$name.$i".toByteArray()).take(32), gift.name[language], FileKind.TEXT, bytes.size.toLong(), ComputerWays.digest(bytes), startMs - gift.agoSeconds * 1000) to bytes
    }

    /** Her files without a computer. */
    fun way(name: String, language: String, startMs: Long) = object : GivenWay {
        override suspend fun given(file: GivenFile) = gifts(name, language, startMs).firstOrNull { it.first.id == file.id }?.let { GivenResult.Here(it.second) } ?: GivenResult.Gone
        override suspend fun forgetGiven(id: String) = true
    }

    fun agent(name: String) = AgentId("sample.$name", "sample.1")

    /** What [name] asks now. Null: nothing, or she has her answer. */
    fun question(name: String, language: String, answers: List<SampleAnswer>): Question? {
        val talk = talks[name] ?: return null
        val asked = talk.asked?.takeIf { answers.none { it.name == name && it.n in talk.outcomes } } ?: return null
        return Question("sample.$name.question", asked.title[language], detail = null, asked.command, isCut = false, isAltered = false, isAnswerable = true,
            asked.choices.map { (n, role, label) -> Question.Choice(n, label[language], role) })
    }

    companion object {
        fun read(text: String) = SampleTalks(JSONObject(text).getJSONArray("agents").objects().associate { agent ->
            val finishes = agent.optJSONObject("finishes")
            agent.getString("name") to Talk(AgentState.of(agent.getString("state")) == AgentState.WORKING, lines(agent.getJSONArray("talk")),
                agent.optJSONArray("gives")?.objects().orEmpty().map { Gift(it.getLong("ago_s"), SampleText.of(it.getJSONObject("name")), SampleText.of(it.getJSONObject("text"))) }, finishes?.getLong("after_s"), finishes?.let { lines(it.getJSONArray("talk")) }.orEmpty(),
                agent.optJSONObject("question")?.let { question ->
                    Asked(SampleText.of(question.getJSONObject("title")), question.getString("command"), question.getJSONArray("choices").objects().map { choice ->
                        Triple(choice.getInt("n"), word<Question.Role>(choice.getString("role")) ?: Question.Role.OTHER, SampleText.of(choice.getJSONObject("label")))
                    })
                },
                agent.optJSONObject("question")?.let(SampleHive::outcomes).orEmpty().mapValues { lines(it.value.getJSONArray("talk")) })
        })

        private fun lines(all: JSONArray) = all.objects().map { line ->
            Line(line.getLong("ago_s"), if (line.getString("who") == "me") TalkItem.Who.ME else TalkItem.Who.AGENT,
                line.optJSONObject("text")?.let(SampleText::of),
                line.optJSONObject("work")?.let { work ->
                    SampleWork(work.getInt("read"), work.getInt("edited"), work.getInt("ran"), work.getInt("other"),
                        work.getJSONArray("steps").objects().map { it.getString("tool") to SampleText.of(it.getJSONObject("title")) })
                })
        }

        private fun JSONArray.objects() = List(length(), ::getJSONObject)
    }
}
