package io.github.umitkacar.kovanz.talk

import android.icu.lang.UCharacter
import android.icu.lang.UCharacterCategory
import android.icu.lang.UProperty
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Question.Role
import io.github.umitkacar.kovanz.contract.TalkText
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** What the host makes of the requests in its own tests: the newest one, and that of 1.2.0, which knows no picture yet. The files are written by android/tools/questions.py and never by hand. */
@RunWith(RobolectricTestRunner::class)
class QuestionsOfTheHostTest {
    private class One(val isOlder: Boolean, test: String, val asked: JSONObject, val sent: JSONObject) { val name = (if (isOlder) "1.2.0, " else "") + "$test: $asked"; val read = Question(sent) }

    private fun file(name: String) = JSONObject(javaClass.getResource("/$name.json")!!.readText())
    private val file = file("questions")
    private val older = file("questions-1.2.0")
    private val all = listOf(file, older).flatMap { host ->
        host.getJSONArray("questions").let { list -> (0 until list.length()).map { n -> list.getJSONObject(n).let { One(host === older, it.getString("test"), it.getJSONObject("asked"), it.getJSONObject("question")) } } }
    }
    private fun differing(isAsMeant: (One) -> Boolean) = all.filterNot(isAsMeant).map { it.name }

    @Test fun eachIsReadAsItWasSent() {
        for ((isOlder, its) in all.groupBy { it.isOlder }) assertTrue("${its.size} questions, $isOlder", its.size > 100)
        assertEquals(emptyList<String>(), differing { one ->
            val sent = one.sent
            one.read.run { listOf(hash, title, detail, command, isCut, isAltered, isAnswerable, choices.map { it.n to it.label }) } ==
                listOf(sent.getString("hash"), sent.getString("title"), if (sent.isNull("detail")) null else sent.getString("detail"), sent.getString("command"), sent.getBoolean("command_cut"), sent.getBoolean("command_altered"), sent.getBoolean("answerable"),
                    sent.getJSONArray("choices").let { list -> (0 until list.length()).map { n -> list.getJSONObject(n).run { getInt("n") to getString("label") } } })
        })
        assertEquals("a plan and her own question are words", emptyList<String>(), differing { it.read.isWords == (it.sent.getString("kind") != "permission") })
    }

    /** Two counts of the same signs: a yes that the host offers and the app holds back is a question that nobody can answer from here. */
    @Test fun aYesIsOpenExactlyWhereTheHostOffersOne() {
        fun One.isOffered() = sent.getJSONArray("choices").let { list -> (0 until list.length()).any { n -> list.getJSONObject(n).getString("role") == "allow" } }
        assertEquals("there are both kinds, or this shows nothing", setOf(true, false), all.map { it.isOffered() }.toSet())
        assertEquals(emptyList<String>(), differing { one -> one.read.open.any { it.role != Role.DENY } == one.isOffered() })
        assertEquals("a no goes wherever anything can be answered", emptyList<String>(), differing { one -> one.read.open.any { it.role == Role.DENY } == one.sent.getBoolean("answerable") })
    }

    /** Each command of these tests as it was asked, and what came of it. */
    private val commands = all.filter { it.asked.opt("tool_name") == "Bash" && !it.read.isCut }.mapNotNull { one ->
        val given = one.asked.opt("tool_input") as? JSONObject ?: return@mapNotNull null
        // With nothing in it a command is not as it has to be, and more beside it stands on the card as well.
        (given.opt("command") as? String)?.takeIf { it.isNotBlank() && given.keys().asSequence().all { key -> key == "command" || key == "description" } }?.let { it to one }
    }

    /** The other way round: where the host found something that nobody would see, the app finds it in the very same words, also when a host were to let it stand. */
    @Test fun whatTheHostWritesOutTheAppWouldNotLetStandEither() {
        assertEquals("there are both kinds, or this shows nothing", setOf(true, false), commands.map { (_, one) -> one.read.isAltered }.toSet())
        val (older, newest) = commands.partition { (_, one) -> one.isOlder }
        assertEquals(emptyList<String>(), newest.filterNot { (raw, one) -> one.read.isAltered == !stands(raw) }.map { it.second.name })
        assertEquals("the older one lets less stand, and never more", emptyList<String>(), older.filterNot { (raw, one) -> one.read.isAltered || stands(raw) }.map { it.second.name })
    }
    private fun stands(raw: String) = TalkText.clean(raw) == raw.replace("\t", "    ")

    /** Beside the host of 1.2.0 a picture that is made of several signs still leaves the no alone, whatever the app knows of it: the host writes it out. */
    @Test fun aPictureCanBeAllowedOnlyWhereTheHostKnowsIt() {
        val refused = commands.filter { (raw, one) -> one.isOlder && one.read.isAltered && stands(raw) }
        assertTrue("or this shows nothing", refused.isNotEmpty())
        for ((raw, one) in refused) assertEquals(raw, listOf(Role.DENY), one.read.open.map { it.role })
        assertEquals("and the newest one lets each of them stand", emptyList<String>(), refused.map { it.first }.filterNot { raw -> commands.any { (its, one) -> its == raw && !one.isOlder && one.read.open.any { it.role == Role.ALLOW } } })
    }

    /** The few words of its own among hers. The app says them in the person's language only when it knows them letter for letter. */
    @Test fun itsOwnWordsAreThoseThatTheAppKnows() {
        val named = all.flatMap { it.read.ownWords }
        assertEquals("each of them is there, or this shows nothing", wordsOfTheComputer.keys, named.map { it.code }.toSet())
        val english: (Int) -> String = { RuntimeEnvironment.getApplication().getString(it) }
        for (one in named) assertEquals(english(wordsOfTheComputer.getValue(one.code)), one.text)
        assertEquals("in English nothing changes", emptyList<String>(), differing { it.read.commandWith(english, english) == it.sent.getString("command") })
        assertEquals("only the end of a line that the host names", emptyList<String>(), differing { one ->
            val lines = one.sent.getString("command").split("\n")
            val said = one.read.commandWith(english) { "X" }!!.split("\n")
            val changed = lines.indices.filter { lines[it] != said[it] }
            lines.size == said.size && changed.toSet() == one.read.ownWords.map { it.line }.toSet() && changed.all { n -> lines[n].removeSuffix(one.read.ownWords.first { it.line == n }.text) + "X" == said[n] }
        })
    }

    /** A host from before would send the command as it came. The yes hangs on what is shown all the same, and not on the signs one by one. */
    @Test fun withoutAWordOfTheHostTheYesHangsOnWhatIsShown() {
        fun asItCame(raw: String, one: One) = Question(JSONObject(one.sent.toString()).put("command", raw).put("command_altered", false))
        assertEquals(emptyList<String>(), commands.filterNot { (raw, one) -> one.isOlder || asItCame(raw, one).canBeAllowed != one.read.isAltered }.map { it.second.name })
    }

    /** The host writes each sign that nobody would see as its number, so there is nothing left that the app would make a blank of. */
    @Test fun nothingOfItBecomesABlank() {
        assertEquals(emptyList<String>(), differing { one ->
            listOfNotNull(one.read.title, one.read.detail, one.read.command).all { TalkText.clean(it) == it.replace("\t", "    ") }
        })
    }

    private fun signsOf(list: String, host: JSONObject = file) = host.getJSONArray(list).let { its -> (0 until its.length()).map(its::getString) }
        .flatMap { its -> its.split('-').map { it.toInt(16) }.let { it.first()..it.last() } }.toSet()

    /** The app has the list of the host once more, for the words that do not come through a question. */
    @Test fun theSignsThatNeverStandAreThoseOfTheHost() {
        val host = signsOf("high")
        assertTrue("${host.size} signs", host.size > 300)
        assertEquals("on both hosts", host, signsOf("high", older))
        // Those that never stand for what Unicode says of them are no matter of the list.
        fun isForItself(sign: Int) = UCharacter.hasBinaryProperty(sign, UProperty.DEFAULT_IGNORABLE_CODE_POINT) || sign == 0x2800 || sign in 0xFFF9..0xFFFC ||
            when (UCharacter.getType(sign).toByte()) {
                UCharacterCategory.CONTROL, UCharacterCategory.FORMAT, UCharacterCategory.PRIVATE_USE, UCharacterCategory.SURROGATE, UCharacterCategory.UNASSIGNED,
                UCharacterCategory.LINE_SEPARATOR, UCharacterCategory.PARAGRAPH_SEPARATOR -> true
                else -> false
            }
        fun named(signs: Iterable<Int>) = signs.filterNot(::isForItself).map { "U+%04X".format(it) }
        assertEquals(named(host.sorted()), named((0..Character.MAX_CODE_POINT).filter(TalkText::isUnsafe)))
    }

    /** In a picture the host lets two signs stand that nobody sees. Where the app has one picture less there is a yes that nobody can give, and one more would be drawn as something else than it is. */
    @Test fun thePicturesThatHoldAHiddenSignAreThoseOfTheHost() {
        fun String.stays() = TalkText.clean(this) == this
        fun kept(picture: (String) -> String) = (0..Character.MAX_CODE_POINT).filter { it !in 0xD800..0xDFFF && picture(String(Character.toChars(it))).stays() }.map { "U+%04X".format(it) }
        fun named(list: String) = signsOf(list).also { assertTrue("${it.size} in $list", it.size > 50) }.sorted().map { "U+%04X".format(it) }
        assertEquals("a picture and no letter", named("as_a_picture"), kept { "$it\uFE0F" })
        assertEquals("the first of two", named("before_a_joiner"), kept { "$it\u200D\uD83D\uDCBB" })
        assertEquals("the second of two", named("behind_a_joiner"), kept { "\uD83D\uDC68\u200D$it" })
        assertEquals("on a key", "#*0123456789".map { "U+%04X".format(it.code) }, kept { "$it\uFE0F\u20E3" })
    }
}
