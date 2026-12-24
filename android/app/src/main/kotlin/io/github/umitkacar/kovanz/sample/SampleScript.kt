package io.github.umitkacar.kovanz.sample

import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.objects
import io.github.umitkacar.kovanz.contract.word
import org.json.JSONArray
import org.json.JSONObject

/** A text in both languages. A missing one fails the reading, so it can never reach the screen. */
data class SampleText(val en: String, val tr: String) {
    operator fun get(language: String) = if (language == "tr") tr else en

    internal constructor(json: JSONObject) : this(json.getString("en"), json.getString("tr"))
}

/**
 * The sample hive a person can look around in before any computer is paired (SampleScript of the iPhone app): the same file. Only
 * data: who is there, what was said, and one question with an outcome for each answer.
 */
class SampleScript private constructor(
    val computer: SampleText, val session: String, val agents: List<Agent>, val projects: List<Folder>,
    /** Whoever a visitor starts. She gets the name of her folder. */ val newcomer: Agent,
    /** In a terminal: beside the wheel while she thinks, and behind a number while she counts. */ val spins: SampleText, val counts: SampleText,
    /** By agent, in the words of the contract already: the list, and each file by its id. */ val changes: Map<String, Prepared>,
) {
    class Step(val tool: String, val title: SampleText)
    class Work(val read: Int, val edited: Int, val ran: Int, val other: Int, val steps: List<Step>)
    /** Words, or work between two of them. */
    class Line(val agoMs: Long, val isMine: Boolean, val text: SampleText?, val work: Work?)
    class Outcome(val state: Pane.State, val task: SampleText, val talk: List<Line>, /** Only for work that ends by itself: how long after the start. */ val afterMs: Long)
    class Choice(val n: Int, val role: String, val label: SampleText, val outcome: Outcome)
    class Question(val title: SampleText, val command: String, val choices: List<Choice>)
    /** A text file that she gave before the visitor came. */
    class Gift(val agoMs: Long, val name: SampleText, val text: SampleText)
    /** A folder in which a visitor can start an agent. */
    class Folder(val name: String, val place: String, val asks: Boolean)
    /** What comes next in her terminal. */
    sealed interface Beat {
        class Print(val afterMs: Long, val pieces: List<SampleText>) : Beat
        /** The last one: she thinks until something else happens. */ class Spin(val seconds: Int) : Beat
        class Count(val to: Long) : Beat
    }
    class Prepared(val list: JSONObject, val files: Map<String, JSONObject>)
    data class Agent(
        val name: String, val program: String, val state: Pane.State, val task: SampleText, val talk: List<Line>, val gives: List<Gift>, val question: Question?,
        /** She works, and this is how it ends while the visitor looks. */ val finishes: Outcome?, /** What she answers to anything a person writes. */ val reply: SampleText,
        val terminal: List<Beat>,
    )

    companion object {
        const val FILE = "sample-hive.json"

        fun read(text: String): SampleScript = JSONObject(text).run {
            check(getInt("version") == 1) { "a sample hive of another version" }
            SampleScript(SampleText(getJSONObject("computer")), getString("session"), getJSONArray("agents").objects().map(::agent),
                getJSONArray("projects").objects().map { Folder(it.getString("name"), it.getString("where"), it.getBoolean("asks")) }, agent(getJSONObject("newcomer")),
                SampleText(getJSONObject("spin_text")), SampleText(getJSONObject("count_text")),
                getJSONObject("changes").let { all -> all.keys().asSequence().associateWith { name -> prepared(all.getJSONObject(name)) } })
        }

        private fun prepared(json: JSONObject) = Prepared(json.getJSONObject("list"), json.getJSONArray("files").objects().associateBy { it.getJSONObject("file").getString("id") })

        private fun agent(json: JSONObject) = Agent(
            json.getString("name"), json.getString("program"), state(json), SampleText(json.getJSONObject("task")), lines(json),
            json.optJSONArray("gives")?.objects().orEmpty().map { Gift(it.getLong("ago_s") * 1000, SampleText(it.getJSONObject("name")), SampleText(it.getJSONObject("text"))) },
            json.optJSONObject("question")?.let(::question), json.optJSONObject("finishes")?.let(::outcome), SampleText(json.getJSONObject("reply")),
            json.getJSONArray("terminal").let { beats -> List(beats.length()) { beat(beats.getJSONArray(it)) } },
        )

        private fun beat(row: JSONArray): Beat = when (val first = row.get(0)) {
            "spin" -> Beat.Spin(row.getInt(1))
            "count" -> Beat.Count(row.getLong(1))
            is Int -> Beat.Print(first.toLong(), (1 until row.length()).map { i -> (row.get(i) as? JSONObject)?.let { SampleText(it) } ?: row.getString(i).let { SampleText(it, it) } })
            else -> error("no beat $first")
        }

        private fun state(json: JSONObject) = json.getString("state").let { word<Pane.State>(it) ?: error("no state $it") }
        private fun outcome(json: JSONObject) = Outcome(state(json), SampleText(json.getJSONObject("task")), lines(json), json.optLong("after_s") * 1000)

        /** A choice that points to another one leads one step on: a file that points in a circle is not read. */
        private fun question(json: JSONObject): Question {
            val choices = json.getJSONArray("choices").objects()
            fun then(choice: JSONObject) = choice.getJSONObject("then")
            return Question(SampleText(json.getJSONObject("title")), json.getString("command"), choices.map { one ->
                val same = then(one).optInt("same_as")
                Choice(one.getInt("n"), one.getString("role"), SampleText(one.getJSONObject("label")), outcome(if (same == 0) then(one) else then(choices.first { it.getInt("n") == same })))
            })
        }

        private fun lines(json: JSONObject) = json.getJSONArray("talk").objects().map { line ->
            Line(line.getLong("ago_s") * 1000, line.getString("who") == "me", line.optJSONObject("text")?.let { SampleText(it) }, line.optJSONObject("work")?.let { work ->
                Work(work.getInt("read"), work.getInt("edited"), work.getInt("ran"), work.getInt("other"), work.getJSONArray("steps").objects().map { Step(it.getString("tool"), SampleText(it.getJSONObject("title"))) })
            })
        }
    }
}
