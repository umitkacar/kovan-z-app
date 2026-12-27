package io.github.umitkacar.kovanz.contract

import io.github.umitkacar.kovanz.contract.TalkTable.Side.START
import io.github.umitkacar.kovanz.contract.TalkText.Block.Code
import io.github.umitkacar.kovanz.contract.TalkText.Block.Heading
import io.github.umitkacar.kovanz.contract.TalkText.Block.Item
import io.github.umitkacar.kovanz.contract.TalkText.Block.Line
import io.github.umitkacar.kovanz.contract.TalkText.Block.Paragraph
import io.github.umitkacar.kovanz.contract.TalkText.Block.Quote
import io.github.umitkacar.kovanz.contract.TalkText.Span
import java.text.Normalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The cases of the iPhone app's TalkTextTests, and those of the reader of bold, italic, code and links, which is our own here. */
@RunWith(RobolectricTestRunner::class)
class TalkTextTest {
    private fun shown(text: String) = TalkText.inline(text).joinToString("") { it.text }

    @Test fun oneOfEachBlock() {
        val text = """
            # Notes are written

            The first line
            and the second.
            - one
              more of one
              - inside
            2. two
            > said before
            > and after
            ---
            ```swift
            let a = 1
                indented
            ```
            | name | state |
            |---|---|
            | a | done |
            End.
        """.trimIndent()
        assertEquals(listOf(
            Heading("Notes are written"), Paragraph("The first line\nand the second."),
            Item("•", 0, "one\nmore of one"), Item("•", 1, "inside"), Item("2.", 0, "two"),
            Quote("said before\nand after"), Line, Code("swift", "let a = 1\n    indented"),
            Code(null, "| name | state |\n|---|---|\n| a | done |", TalkTable(listOf("name", "state"), listOf(START, START), listOf(listOf("a", "done")))), Paragraph("End."),
        ), TalkText.blocks(text))
    }

    @Test fun aSentenceBetweenTwoQuotesStaysBetweenThem() =
        assertEquals(listOf(Quote("a"), Paragraph("b"), Quote("c")), TalkText.blocks("> a\nb\n> c"))

    @Test fun codeKeepsWhatLooksLikeMarkdown() {
        assertEquals(listOf(Code(null, "# not a heading\n- not a list\n\n| x |")), TalkText.blocks("```\n# not a heading\n- not a list\n\n| x |\n```"))
        assertEquals(listOf(Code(null, "```\ninner\n```")), TalkText.blocks("````\n```\ninner\n```\n````"))
        assertEquals("cut inside a code block", listOf(Code("bash", "still being writ")), TalkText.blocks("```bash\nstill being writ"))
    }

    @Test fun ordinarySentencesAreNotMarkdown() {
        for (text in listOf("#48 is open", "3.5 seconds", "-5 degrees", "a | b", "| alone", "1234. year", "*bold* start", "```one line```"))
            assertEquals(listOf(Paragraph(text)), TalkText.blocks(text))
    }

    @Test fun turkishStaysAsItIs() {
        val text = "Şu çığ gibi büyüyen işi, İzmir'de IŞIĞI görünce bitirdik: ğüşıöç ĞÜŞİÖÇ"
        assertEquals(listOf(Paragraph(text)), TalkText.blocks(text))
        assertEquals(text, TalkText.clean(text))
        assertEquals("İşi bitirdik", shown("**İşi** `bitirdik`"))
    }

    @Test fun noWordIsLost() {
        val all = TalkText.blocks("# A b\nc d\n\n- e\n  f\n1) g\n> h\n```x\ni j\n```\n| k |\n| l |\n***\nm").toString()
        for (letter in "Abcdefghijklm") assertTrue("$letter is missing", letter in all)
    }

    @Test fun linksShowTheirAddress() {
        assertEquals("see the docs (https://example.com/a) and https://example.com/b and pic (https://example.com/c.png)",
            shown("see [the docs](https://example.com/a) and <https://example.com/b> and ![pic](https://example.com/c.png)"))
        assertEquals("a (https://example.com/__x__)", shown("[a](https://example.com/__x__)"))
        assertEquals("a (https://example.com/b_(c)).", shown("[a](https://example.com/b_(c))."))
        val twice = "[https://example.com/a](https://example.com/a)"
        assertEquals("as written, for one of the two would be missing", twice, shown(twice))
    }

    @Test fun nothingIsHiddenByMarkdown() {
        for (text in listOf(
            "before [](https://example.com/a) after", "![](https://example.com/a.png)", "[a]: https://example.com/a",
            "[ok](https://example.com/a \"another title\")", "AT&amp;T", "x &#x202E; y", "x &#8203; y", "x &#27; y", "&#x1b;[31m",
            "[x]: https://example.com 'title'\nnext line", "&rlm;a", "&ZeroWidthSpace;a", "&#7;", "&#xE0041;", "[a&#8238;b](https://example.com)",
        )) assertEquals("shown as it was written", text, shown(text))
        assertEquals("also without blocks before it", "a  b", shown("a \u202Eb"))
    }

    @Test fun namesAndSumsKeepTheirSigns() {
        for (text in listOf("__init__.py and __main__", "2*3*4=24", "snake_case_name", "a * b * c", "~/.config/*.json", "*", "**", "****", "[", "\\", "a_", "`a", "```",
            "https://example.com/__x__/a_b", "see https://example.com/__init__.py now", "https://example.com/2*3", "https://example.com/_a_/b"))
            assertEquals(text, shown(text))
        for ((text, words) in listOf("`__init__` stays" to "__init__ stays", "``a ` b*c*d`` e" to "a ` b*c*d e",
            "an open ` tick __x__" to "an open ` tick __x__", "**kovan**ın adı" to "kovanın adı", "\\*a\\*" to "*a*"))
            assertEquals(words, shown(text))
    }

    @Test fun boldItalicAndCodeKeepTheirLook() {
        assertEquals(listOf(Span("a "), Span("b", bold = true), Span(" "), Span("c", italic = true), Span(" "), Span("d & e", code = true)),
            TalkText.inline("a **b** *c* `d & e`"))
        assertEquals(listOf(Span("a ", bold = true), Span("b*", bold = true, code = true)), TalkText.inline("**a `b*`**"))
        assertEquals(listOf(Span("a", bold = true, italic = true), Span(" "), Span("b", italic = true)), TalkText.inline("***a*** _b_"))
    }

    @Test fun signsThatHideOrTurnWordsNeverReachTheScreen() {
        assertEquals("a [31mb c d    e\nf", TalkText.clean("a\u001B[31mb\u202Ec\u200Bd\te\nf"))
        assertEquals(listOf(Paragraph("one\ntwo\nthree")), TalkText.blocks("one\r\ntwo\rthree"))
        assertEquals("the joiners of an emoji stay", "👩‍💻 ❤️", TalkText.clean("👩‍💻 ❤️"))
        assertEquals("the same joiners do not hide between letters", "a b 1 ", TalkText.clean("a\u200Db\uFE0F1\uFE0F"))
        assertEquals("a b c d e", TalkText.cleanLine("a\u3164b\u2028c\u00ADd\uFFFCe"))
        assertEquals("ok [31m x  ", TalkText.cleanLine("ok\u001B[31m\u202Ex\uDB40\uDC41\uFE0F"))
        assertEquals("Çalışıyor ✓", TalkText.cleanLine("Çalışıyor ✓"))
        assertEquals("one line", "a b c", TalkText.cleanLine("a\nb\tc"))
        assertEquals("", TalkText.cleanLine(null))
    }

    /** They stand in what agents write all day long. */
    @Test fun aPictureStaysAsItCame() {
        for (emoji in listOf("\u26A0\uFE0F", "\u2764\uFE0F", "\uD83D\uDEE0\uFE0F", "1\uFE0F\u20E3", "#\uFE0F\u20E3", "\uD83D\uDC68\u200D\uD83D\uDCBB", "\uD83E\uDDD1\uD83C\uDFFD\u200D\uD83D\uDCBB",
            "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67", "\uD83D\uDC69\u200D\u2764\uFE0F\u200D\uD83D\uDC8B\u200D\uD83D\uDC68", "\uD83C\uDFF3\uFE0F\u200D\uD83C\uDF08", "\u2728", "\uD83C\uDDF9\uD83C\uDDF7"))
            for (text in listOf(emoji, "a${emoji}b", "$emoji$emoji", "\t$emoji\n1$emoji")) assertEquals(text.replace("\t", "    "), TalkText.clean(text))
    }

    /** Anywhere else the same two hide something, or say that two are one which are not. */
    @Test fun outsideOfAPictureTheSameSignsHide() {
        for ((text, seen) in listOf("rm\uFE0F x" to "rm  x", "r\u200Dm" to "r m", "1\uFE0F" to "1 ", "1\u20E3" to "1 ", "\u26A0\uFE0F\uFE0F" to "\u26A0\uFE0F ", "\u26A0\uFE0F\u200Drm" to "\u26A0\uFE0F rm",
            "\uD83D\uDC68\u200D" to "\uD83D\uDC68 ", "\uD83D\uDC68\u200Drm" to "\uD83D\uDC68 rm", "\u200D\uD83D\uDCBB" to " \uD83D\uDCBB", "\uD83D\uDC68\u200B\uD83D\uDCBB" to "\uD83D\uDC68 \uD83D\uDCBB",
            "\uD83D\uDC68\u200D\uD83D\uDCBB\u200Drm" to "\uD83D\uDC68\u200D\uD83D\uDCBB rm", "\uD83D\uDE80\uFE0F" to "\uD83D\uDE80 ", "\u26A0\uFE0E" to "\u26A0 ", "\u26A0\uFE0F\u0301" to "\u26A0\uFE0F ", "1\uFE0F\u20E3\u0301" to "1\uFE0F\u20E3 "))
            assertEquals(seen, TalkText.clean(text))
    }

    /** They stand one on the other, and the line beside them is where they end. */
    @Test fun aLetterBearsNoPileOfMarks() {
        fun both(text: String) = listOf(TalkText.clean(text), TalkText.cleanLine(text))
        fun gone(marks: Int) = listOf(" ".repeat(marks), " ".repeat(marks))
        assertEquals("one above", listOf("e\u033Fx", "e\u033Fx"), both("e\u033Fx"))
        for (mark in listOf("\u0301", "\u033F", "\u0336", "\u0332", "\u20D2", "\uFE20")) for (times in listOf(2, 3, 30))
            assertEquals("$times of ${mark[0].code.toString(16)}", gone(times).map { "x${it}y" }, both("x" + mark.repeat(times) + "y"))
        assertEquals("different ones", gone(3).map { "x$it" }, both("x\u0305\u0332\u0336"))
        assertEquals("a letter that has one already", gone(2).map { "\u1EBF$it" }, both("\u1EBF\u0305\u033F"))
        assertEquals("on nothing", gone(1).map { "a $it" }, both("a \u0301"))
        assertEquals("at the beginning", gone(1), both("\u0301"))
        assertEquals("on an emoji, behind what belongs to it", listOf("❤\uFE0F ", "❤  "), both("❤\uFE0F\u0301"))
        assertEquals("what nobody sees parts no pile", listOf("x\u0305  ", "x\u0305  "), both("x\u0305\u034F\u0305"))
        assertEquals("round a letter", gone(1).map { "a$it" }, both("a\u20DD"))
        assertEquals("of a script, three above and below", List(2) { "\u05D0" + "\u05B8".repeat(3) }, both("\u05D0" + "\u05B8".repeat(3)))
        assertEquals("and no more", gone(4).map { "\u05D0$it" }, both("\u05D0" + "\u05B8".repeat(4)))
        assertEquals("those with a place of their own, six", List(2) { "\u1000" + "\u102D".repeat(6) }, both("\u1000" + "\u102D".repeat(6)))
        assertEquals("and no more", gone(7).map { "\u1000$it" }, both("\u1000" + "\u102D".repeat(7)))
        for (plain in listOf("e", "7", "e ", "-", "")) assertEquals("of a script, on '$plain'", gone(1).map { "$plain$it" }, both("$plain\u0E34"))
        assertEquals("on a letter of the script", List(2) { "\u0E01\u0E34" }, both("\u0E01\u0E34"))
        assertEquals("one that draws itself onto the letter before it", gone(1).map { "e$it" }, both("e\uA8FA"))
        assertEquals("the next letter begins anew", listOf("e\u033Fe\u033F", "e\u033Fe\u033F"), both("e\u033Fe\u033F"))
    }

    /** Vowels without a class, and one sign that goes down with each. */
    @Test fun twoMarksOfThaiOrLaoAndTwoLongVowelsOfTibetanStay() {
        for ((letter, mark) in listOf("\u0E01" to "\u0E34", "\u0E01" to "\u0E49", "\u0E01" to "\u0E38", "\u0E81" to "\u0EB4", "\u0915" to "\u0E34", "\u0F40" to "\u0F71", "\u0F40" to "\u0F77", "\u0F40" to "\u0F79")) {
            assertEquals("two", letter + mark.repeat(2), TalkText.clean(letter + mark.repeat(2)))
            for (times in 3..6) assertEquals("$times of ${mark[0].code.toString(16)}", letter + " ".repeat(times), TalkText.clean(letter + mark.repeat(times)))
        }
        assertEquals("different ones", "\u0E01   ", TalkText.cleanLine("\u0E01\u0E34\u0E38\u0E49"))
        assertEquals("of the long a as well", "\u0F40   ", TalkText.cleanLine("\u0F40\u0F71\u0F77\u0F79"))
    }

    /** Each letter has one mark alone there, so that no count of marks sees it. */
    @Test fun twoLettersHangUnderOneAndNoMore() {
        for ((letter, hook) in listOf("\u1780" to "\u17D2", "\uD804\uDD07" to "\uD804\uDD33")) for (mark in listOf("", if (hook == "\u17D2") "\u17C9" else "\uD804\uDD27")) {
            fun chain(by: String, times: Int) = letter + "$by$letter$mark".repeat(times) + "x"
            for (times in 1..2) assertEquals("$times", chain(hook, times), TalkText.clean(chain(hook, times)))
            for (times in 3..6) assertEquals("$times", chain(" ", times), TalkText.cleanLine(chain(hook, times)))
            assertEquals("the next word begins anew", chain(hook, 2) + chain(hook, 2), TalkText.clean(chain(hook, 2) + chain(hook, 2)))
        }
        val from = System.nanoTime()
        assertEquals("a long one", "\u1780" + " \u1780".repeat(100_000), TalkText.clean("\u1780" + "\u17D2\u1780".repeat(100_000)))
        val took = (System.nanoTime() - from) / 1_000_000
        assertTrue("$took ms", took < 1_000)
    }

    /** Some signs stand out of their line without any pile. */
    @Test fun aSignThatIsHigherThanItsLineIsABlank() {
        for (sign in listOf("\u1CD0", "\u1CF2", "\uA8E0", "\uA8F0", "\uA983", "\uA9BD", "\u1B6D", "\u2DFF", "\uD834\uDD1E", "\uD834\uDD1F", "\uD834\uDD72", "\uD808\uDC31", "\uD807\uDCB2", "\uD83A\uDCD6")) for (text in listOf(TalkText.clean("\u0915$sign!"), TalkText.cleanLine("\u0915$sign!"))) assertEquals("\u0915 !", text)
        for (beside in listOf("\u0628\u08E9", "\uA995\uA982", "\uD808\uDC30", "\uD808\uDC32")) assertEquals("the one beside it stays", beside, TalkText.cleanLine(beside))
    }

    /** Unicode sorts the marks of one letter, and some take the square of their number for it. */
    @Test(timeout = 20_000) fun aHeapOfMarksStopsNobody() {
        TalkText.clean("warm: \u1EBF\u0305\u033F")
        val heap = "a" + "\u0345".repeat(50_000) + "\u0334".repeat(50_000) + "b"
        val from = System.nanoTime()
        assertEquals("a" + " ".repeat(100_000) + "b", TalkText.clean(heap))
        val took = (System.nanoTime() - from) / 1_000_000
        assertTrue("$took ms", took < 1_000)
    }

    /** Typed apart or in one piece. */
    @Test fun wordsOfLivingLanguagesStayWhole() {
        for (word in WORDS) for (form in listOf(Normalizer.Form.NFC, Normalizer.Form.NFD)) Normalizer.normalize(word, form).let {
            assertEquals(it, TalkText.clean(it))
            assertEquals(it, TalkText.cleanLine(it))
        }
    }

    /** Only a box of code keeps its tabs, and it begins and ends where the glass draws it. */
    @Test fun aTabOutlivesTheCopyInABoxOfCodeAlone() {
        for ((written, copied) in listOf(
            "a\tb" to "a    b", "`a\tb`" to "`a    b`", "|a\t|\n|-|" to "|a    |\n|-|",
            "```\n\ta\n\tb\n```\n\tc" to "```\n\ta\n\tb\n```\n    c",
            "~~~ make\n\ta\n```\n\tb\n~~~\n\tc" to "~~~ make\n\ta\n```\n\tb\n~~~\n    c",
            "````\n```\n\ta\n`````\n\tb" to "````\n```\n\ta\n`````\n    b",
            "\t```\n\ta\n\t```\n\tb" to "    ```\n\ta\n    ```\n    b",
            "``` a ` b\n\tc" to "``` a ` b\n    c",
            "still written:\n```\n\ta" to "still written:\n```\n\ta",
        )) {
            assertEquals(written, copied, TalkText.toCopy(written))
            assertEquals("the glass draws blanks: $written", copied.replace("\t", "    "), TalkText.clean(written))
        }
        assertEquals("what nobody sees is not copied there either", "```\n\ta [31m b c\n```", TalkText.toCopy("```\n\ta\u001B[31m\u202Eb\u200Bc\n```"))
    }

    /** A blank behind the "\\" at the end of a line, and the shell takes the next line for a command of its own. */
    @Test fun aCopiedLineEndsWhereTheGlassEndsIt() {
        for (end in listOf("\r\n", "\r", "\n")) {
            val written = listOf("Run:", "```", "\tdocker run \\", "\t  app", "```", "so.")
            assertEquals("Run:\n```\n\tdocker run \\\n\t  app\n```\nso.", TalkText.toCopy(written.joinToString(end)))
            assertEquals(listOf(Paragraph("Run:"), Code(null, "    docker run \\\n      app"), Paragraph("so.")), TalkText.blocks(written.joinToString(end)))
        }
        assertEquals("an empty line stays one", "a\n\nb", TalkText.toCopy("a\r\n\r\nb"))
    }

    /** Asked from Unicode: not seen, private, not given out, a separator, half a sign; and two kinds by hand. */
    @Test fun aSignThatNobodySeesIsNeverPartOfAName() {
        for (sign in listOf(0x206A, 0xE000, 0x10FFFD, 0x0378, 0xFFFF, 0x2028, 0x2029, 0x7F, 0xD800, 0x2800, 0xFFF9, 0xFFFB, 0x180F, 0xE0041, 0x1D173))
            assertEquals("U+%04X".format(sign), "ada", TalkText.seen("ada" + String(intArrayOf(sign), 0, 1)))
        assertEquals("a blank that is another sign", "my docs", TalkText.seen("\u00A0my\u2003 docs\u3000"))
        for (name in listOf("Çağrı-ğüşıöç İ", "ада", "日本", "عمر", "ada 🐝", "a_b.c/d"))
            assertEquals("stays as it is", name, TalkText.seen(name))
    }

    /** Twice the text may take about twice the work, also for marks that nothing closes. */
    @Test(timeout = 20_000) fun aLongAnswerDoesNotGrowTooFast() {
        val long = 100_000
        for (part in listOf("**a ", "*a ", "_a ", "[", "[a](", "[a](x", "`a ``b ", "<https://", "A **b** and `c`, 2*3 and __x__. ", "**a *b "))
            assertTrue(TalkText.inline(part.repeat(long / part.length)).isNotEmpty())
    }

    companion object {
        /** Turkish, Vietnamese, Yoruba, Navajo, Greek, Hebrew with points and with accents, Arabic with vowels, Persian, Hindi, Bengali, Tamil, Thai, Lao, Khmer, Tibetan, Burmese. */
        val WORDS = listOf(
            "Çalışıyor, İzmir ığüşöç", "tiếng Việt đặc biệt", "ọ̀rọ̀ Yorùbá", "Diné bizaad ąąʼ", "ᾧ τινι ἄνθρωπος", "שָׁלוֹם שּׁ", "בְּרֵאשִׁ֖ית", "مُحَمَّدٌ رَسُولُ", "گفت‌وگو".replace("\u200C", ""),
            "हिन्दी क़ुरआन में", "वर्त्स्य कार्त्स्न्य एक्स्ट्रा", "\u0F66\u0F92\u0FB2\u0F71\u0F74", "বাংলা কর্ম্ম", "தமிழ் கொள்கை", "ที่นี่ น้ำ ผู้ใหญ่", "ນ້ຳ ເປັນ", "ខ្មែរ ស្ត្រី", "བསྒྲུབས བོད་སྐད", "လျှို့ဝှက် မြန်မာ ကျွန်ုပ်", "за\u0301мок", "がぎぱ", "한국어", "👍",
        )
    }
}
