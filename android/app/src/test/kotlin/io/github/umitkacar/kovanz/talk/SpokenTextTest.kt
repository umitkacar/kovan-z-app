package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.talk.SpokenText.Language.ENGLISH
import io.github.umitkacar.kovanz.talk.SpokenText.Language.TURKISH
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SpokenTextTest {
    /** The case of TalkTextTests of the iPhone app, word for word but for one blank and the table, which is code there. */
    @Test fun theEarGetsNoCodeAndNoLongAddress() {
        val text = """
            ## Hazır
            **Üç** başlık, `README.md` dosyasında. [Belge](https://example.com/a/b?c=d) ve https://www.example.com/uzun/yol?x=1 burada.
            ```sh
            kovan start
            ```
            | a | b |
            |---|---|
            ---
            - Şimdi *İzmir* notları
        """.trimIndent()
        assertEquals(listOf(Spoken.Words("Hazır"), Spoken.Words("Üç başlık, README.md dosyasında. Belge ve example.com burada."), Spoken.Code, Spoken.Table, Spoken.Words("Şimdi İzmir notları")), SpokenText.of(text))
        assertEquals(listOf(Spoken.Code), SpokenText.of("```\nx\n```"))
        assertEquals(emptyList<Spoken>(), SpokenText.of("…"))
    }

    @Test fun nothingHiddenIsRead() = assertEquals(listOf(Spoken.Words("a b")), SpokenText.of("a\u202Eb"))

    /** A tab is four blanks. The bound is far more than it needs, for a computer that has much to do. */
    @Test fun aLongRowOfBlanksTakesNoLongTime() {
        val row = "\t".repeat(16_000)
        val beginMs = System.nanoTime() / 1_000_000
        assertEquals(listOf(Spoken.Words("a${" ".repeat(64_000)}b")), SpokenText.of("a${row}b"))
        val tookMs = System.nanoTime() / 1_000_000 - beginMs
        assertTrue("$tookMs ms", tookMs < 2_000)
        assertEquals("the blanks before an address go with it", listOf(Spoken.Words("The page is new")), SpokenText.of("The page$row(https://example.org/a) is new"))
    }

    @Test fun theAnswerDecidesTheLanguage() {
        fun of(text: String, app: SpokenText.Language) = SpokenText.languageOf(SpokenText.of(text), app)
        for (app in SpokenText.Language.entries) {
            assertEquals(TURKISH, of("Testler geçti. Değişikliği şimdi birleştireyim mi?", app))
            assertEquals(TURKISH, of("Tamam, dosya hazir ve testler de oldu", app))
            assertEquals(ENGLISH, of("All tests pass. Shall I merge the change now?", app))
            assertEquals("a Turkish name in an English sentence", ENGLISH, of("The file for Ayşe is done, and it is in the folder that you have on the desk.", app))
            assertEquals("too little to tell", app, of("OK 42", app))
        }
    }

    private fun voice(name: String, language: String, isFromTheNet: Boolean = false, isInstalled: Boolean = true, quality: Int = 300) = SpeechVoice(name, language, isFromTheNet, isInstalled, quality)

    /** The better voice of the net would carry the answer away. */
    @Test fun aVoiceOfTheNetIsNeverTaken() {
        val all = listOf(voice("tr-net", "tr", isFromTheNet = true, quality = 500), voice("tr-local", "tr"), voice("en-local", "en", quality = 400))
        assertEquals("tr-local", SpeechVoice.best(all, TURKISH)?.name)
        assertNull(SpeechVoice.best(all.filterNot { it.name == "tr-local" }, TURKISH))
        assertEquals("three letters, as some speech apps have it", "tr3", SpeechVoice.best(listOf(voice("tr3", "tur"), voice("en3", "eng")), TURKISH)?.name)
        assertNull(SpeechVoice.best(listOf(voice("fi", "fin")), ENGLISH))
        assertNull("not loaded yet", SpeechVoice.best(listOf(voice("tr", "tr", isInstalled = false)), TURKISH))
        assertEquals("the best, and always the same of two", "b1", SpeechVoice.best(listOf(voice("b2", "en", quality = 400), voice("b1", "en", quality = 400), voice("a", "en")), ENGLISH)?.name)
    }

    /** A speech app refuses what is too long, and says nothing at all then. */
    @Test fun aLongPieceIsCutAtABlank() {
        val text = (1..400).joinToString(" ") { "word$it" }
        val pieces = text.chunkedAtBlanks(100)
        assertTrue(pieces.all { it.length <= 100 && !it.startsWith(" ") })
        assertEquals(text, pieces.joinToString(" "))
        assertEquals(listOf("aaaa", "aa"), "aaaaaa".chunkedAtBlanks(4))
        assertEquals("a sign of two halves stays whole", listOf("aaa", "🐝b"), "aaa🐝b".chunkedAtBlanks(4))
        assertEquals(listOf("short"), "short".chunkedAtBlanks(100))
    }
}
