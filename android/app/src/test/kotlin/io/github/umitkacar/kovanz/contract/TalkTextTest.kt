package io.github.umitkacar.kovanz.contract

import io.github.umitkacar.kovanz.contract.TalkText.Block.Code
import io.github.umitkacar.kovanz.contract.TalkText.Block.Heading
import io.github.umitkacar.kovanz.contract.TalkText.Block.Item
import io.github.umitkacar.kovanz.contract.TalkText.Block.Line
import io.github.umitkacar.kovanz.contract.TalkText.Block.Paragraph
import io.github.umitkacar.kovanz.contract.TalkText.Block.Quote
import io.github.umitkacar.kovanz.contract.TalkText.Span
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
            Code(null, "| name | state |\n|---|---|\n| a | done |"), Paragraph("End."),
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
}
