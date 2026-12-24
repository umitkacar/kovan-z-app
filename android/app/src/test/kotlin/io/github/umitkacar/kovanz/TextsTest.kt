package io.github.umitkacar.kovanz

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.w3c.dom.Element

/** Every text exists in English and in Turkish, in the words of the iPhone app. */
@RunWith(RobolectricTestRunner::class)
class TextsTest {
    private val main = File(System.getProperty("kovanz.main")!!)
    private val english = texts("values")
    private val turkish = texts("values-tr")
    private val iPhone = iPhoneTexts(File(System.getProperty("kovanz.texts")!!).readText())

    /** What the iPhone app has no words for: its camera, its key store and its two pairings are others, and it can hold several computers. */
    private val onlyHere = setOf("language", "keep_this_talk_open", "send_now", "she_breaks_off", "what_you_shared_waits", "screen_not_certain", "this_phone_can_write_now", "pair_command", "pair_step_scan", "pairing_not_readable", "waits_for_network", "key_lost", "needs_screen_lock", "unlock_once", "could_not_sign", "computer_too_old", "could_not_unpair", "only_a_sample", "every_set_says_the_same", "finger_face_or_screen_lock", "no_lock_no_door", "when_the_bees_dance", "another_app_draws_over", "stop_not_sent", "does_my_keyboard_learn", "keyboard_is_asked", "i_cannot_take_a_screenshot", "no_screenshots_while_paired", "files_left_out.one", "files_left_out.other", "code_is_on_the_screen", "no_voice_without_the_net", "who_reads_aloud", "the_speech_app_reads", "cannot_read_now", "no_camera_allowed", "camera_only_for_the_code", "only_then_the_phone_can_say", "only_the_one_called_on_device", "the_words_wait_in_the_field", "cannot_listen_now", "go_on", "how_do_i_speak", "tap_the_microphone", "where_no_microphone_stands", "files_not_taken_yet.one", "files_not_taken_yet.other", "files_not_arrived.one", "files_not_arrived.other", "given_not_shared", "given_page_of", "given_first_pages", "listens_for_agents", "tell_me_who_waits", "what_alerts_promise", "alerts_name_nobody", "alerts_without_errors", "alerts_can_be_late", "alerts_and_the_network", "alerts_and_your_phone", "computer_ended_alerts", "alerts_not_switched", "computer_not_told", "computer_may_list_it", "listens_and_one_waits", "a_computer_out_of_reach", "not_listening_out_of_reach", "nobody_waits_any_more", "trial_of_this_phone", "trial_not_from_computer", "trial_is_shown", "trial_is_not_shown", "what_a_trial_is", "computer_heard_now", "computer_not_heard_yet", "computer_heard_minutes.one", "computer_heard_minutes.other", "show_the_list", "state_assigning", "where_does_it_go", "nothing_is_sent_yet", "files_go_when_chosen", "only_the_first_letters_fit", "shared_words_are_quoted", "shared_words_are_long.one", "shared_words_are_long.other", "your_computer", "pair_first_then_share", "who_waits", "quiet_for_an_hour", "quiet_until", "read_ago", "heard_ago", "nobody_needs_you", "nobody_waited_then", "no_reading_comes_now", "not_all_could_be_read", "waited_and_worked_before", "open_to_read_anew", "last_read", "computers_not_counted.one", "computers_not_counted.other", "what_the_bee_shows", "just_now", "minutes_ago", "quiet_but_for_a_trial")

    /** Name, or name and plural form, to text, of every file in the folder; as written there, before Android can fall back to English. */
    private fun texts(folder: String): Map<String, String> {
        val files = main.resolve("res/$folder").listFiles { file -> file.extension == "xml" }!!
        val roots = files.map { DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it).documentElement }
        fun children(of: Element) = (0 until of.childNodes.length).map { of.childNodes.item(it) }.filterIsInstance<Element>()
        return roots.flatMap(::children).flatMap { entry ->
            when (entry.tagName) {
                // Android wants a sign before an apostrophe; a person never sees it.
                "string" -> listOf(entry.getAttribute("name") to entry.textContent.replace("\\'", "'"))
                "plurals" -> children(entry).map { "${entry.getAttribute("name")}.${it.getAttribute("quantity")}" to it.textContent }
                "style", "color" -> emptyList()
                else -> error("${entry.tagName} is not known here")
            }
        }.toMap()
    }

    /** The pairs of English and Turkish in the iPhone app's catalog, with Android's signs for arguments. */
    private fun iPhoneTexts(catalog: String): Set<Pair<String, String>> {
        val strings = JSONObject(catalog).getJSONObject("strings")
        fun JSONObject.value() = getJSONObject("stringUnit").getString("value")
        fun forms(side: JSONObject?, key: String): Map<String, String> {
            val plural = side?.optJSONObject("variations")?.getJSONObject("plural")
            return when {
                side == null -> mapOf("" to key)
                plural != null -> plural.keys().asSequence().associateWith { plural.getJSONObject(it).value() }
                else -> mapOf("" to side.value())
            }
        }
        // Several arguments stand in their order there. Android wants the number of each one written down.
        fun android(text: String): String {
            val plain = text.replace("lld", "d").replace('@', 's')
            val bare = Regex("%[sd]")
            if (bare.findAll(plain).count() < 2) return plain
            var number = 0
            return bare.replace(plain) { "%" + ++number + '$' + it.value.last() }
        }
        return strings.keys().asSequence().flatMap { key ->
            val sides = strings.getJSONObject(key).optJSONObject("localizations")
            val tr = forms(sides?.optJSONObject("tr"), key)
            forms(sides?.optJSONObject("en"), key).map { (form, en) -> android(en) to android(tr[form] ?: "") }
        }.toSet()
    }

    /** Everything that would show a person the wrong language. Empty when all is well. */
    private fun problems(en: Map<String, String>, tr: Map<String, String>): List<String> = buildList {
        val argument = Regex("""%(?:\d+\$)?[a-z]""")
        fun arguments(text: String) = argument.findAll(text).map { it.value }.sorted().toList()
        (en.keys - tr.keys).forEach { add("no Turkish: $it") }
        (tr.keys - en.keys).forEach { add("no English: $it") }
        (en.entries + tr.entries).filter { it.value.isBlank() }.forEach { add("empty: ${it.key}") }
        for (name in en.keys intersect tr.keys) {
            if (arguments(en.getValue(name)) != arguments(tr.getValue(name))) add("other arguments: $name")
            if (name !in onlyHere && en.getValue(name) to tr.getValue(name) !in iPhone) add("not the words of the iPhone app: $name")
        }
    }

    @Test fun everyTextIsThereInBothLanguages() {
        assertTrue("next to nothing was read", english.size > 10 && iPhone.size > 200)
        assertEquals(emptyList<String>(), problems(english, turkish))
        assertEquals("en" to "tr", english["language"] to turkish["language"])
    }

    @Test fun theCheckSeesEachKindOfFault() {
        assertEquals(listOf("no Turkish: hive"), problems(english, turkish - "hive"))
        assertEquals(listOf("no Turkish: agents_need_you.other"), problems(english, turkish - "agents_need_you.other"))
        assertEquals(listOf("no English: old"), problems(english, turkish + ("old" to "Eski")))
        assertTrue("empty: hive" in problems(english, turkish + ("hive" to " ")))
        assertTrue("other arguments: count_done" in problems(english, turkish + ("count_done" to "bitti")))
        assertEquals(listOf("not the words of the iPhone app: hive"), problems(english, turkish + ("hive" to "Arı kovanı")))
    }

    @Test fun theAppHasOneNameInEachLanguage() {
        assertEquals("Hive-Z" to "Kovan-Z", english["app_name"] to turkish["app_name"])
        assertTrue("""android:label="@string/app_name"""" in main.resolve("AndroidManifest.xml").readText())
    }

    /** A sentence in the code cannot be translated. Two words in a row are a text for a person, and so is one that is drawn; those of a crash are not. */
    @Test fun noSentenceStandsInTheCode() {
        // KOVAN's own words for a state (Words of the iPhone app) and for the program of an agent: compared, and shown only as a text of ours.
        val ofKovan = setOf("needs you", "turn failed", "unsent input", "Claude Code")
        val literal = Regex(""""((?:[^"\\]|\\.)*)"""")
        val sentence = Regex("""\p{L}{2,} +\p{L}{2,}""")
        val sources = main.resolve("kotlin").walk().filter { it.extension == "kt" }.toList()
        assertTrue(sources.size > 5)
        val found = sources.flatMap { file ->
            file.readLines().filterNot { "error(" in it || "check(" in it }.flatMap { line -> literal.findAll(line).map { it.groupValues[1] } }
                .filter { it !in ofKovan && sentence.containsMatchIn(it) }.map { "${file.name}: $it" }
        }
        assertEquals(emptyList<String>(), found)
        val drawn = Regex("""\b(Text|Word)\(\s*(\w+ = )?"\p{L}|contentDescription = "\p{L}""")
        assertEquals(emptyList<String>(), sources.filter { drawn.containsMatchIn(it.readText()) }.map { it.name })
    }
}
