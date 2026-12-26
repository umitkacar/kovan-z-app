package io.github.umitkacar.kovanz.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cases of the iPhone app (WebAddressTests). */
class WebAddressTest {
    private fun found(text: String) = WebAddress.all(text).map { text.substring(it.range) }

    @Test fun anAddressEndsWhereTheSentenceGoesOn() {
        assertEquals(listOf("https://example.org/a_b?x=1&y=2#top", "http://localhost:3000"), found("See https://example.org/a_b?x=1&y=2#top. Then http://localhost:3000, please"))
        assertEquals(listOf("https://example.org/a", "https://example.org/b", "https://example.org/c", "https://example.org/d"),
            found("(https://example.org/a) [https://example.org/b] \"https://example.org/c\" <https://example.org/d>"))
        assertEquals("a bracket of its own stays", listOf("https://en.example.org/wiki/Bee_(insect)"), found("https://en.example.org/wiki/Bee_(insect)"))
        assertEquals(listOf("https://example.org/x"), found("docs (https://example.org/x)…"))
        assertEquals(listOf("HTTPS://Example.org/A"), found("HTTPS://Example.org/A"))
    }

    /** Android gives https to a browser and HTTPS to nobody. What the person reads is what is opened. */
    @Test fun theSchemeIsWrittenSmall() {
        for ((text, shown) in listOf("HTTPS://example.org" to "https://example.org", "Http://example.org/HTTP://A" to "http://example.org/HTTP://A")) assertEquals(shown, WebAddress.of(text)!!.shown)
        assertTrue(WebAddress.of("HTTP://example.org")!!.isOpenToOthers)
        val (found) = WebAddress.all("see HTTPS://example.org/a.")
        assertEquals("and it is found where it stands", 4..24, found.range)
    }

    @Test fun onlyPagesAreAddresses() {
        for (text in listOf("file:///etc/passwd", "javascript:alert(1)", "tel:112", "ssh://example.org", "example.org", "xhttps://example.org", "http\u017F://example.org", "https://", "http:example.org", "https:///a"))
            assertEquals(text, emptyList<String>(), found(text))
        for (text in listOf("app-settings:x", "kovan://pair?v=1", "intent://example.org#Intent;end", " https://example.org", "https://example.org/a b", "https://example.org:99999", "https://example.org:x", "https://..."))
            assertNull(text, WebAddress.of(text))
    }

    /** What looks like one page and leads to another. */
    @Test fun anAddressThatHidesItsHostIsNone() {
        for (text in listOf("https://bank.example@other.example/", "https://bank.example:443@other.example/", "https://b\u0430nk.example/", "https://example.org\u202E/a", "https://exa\u200Bmple.org/"))
            assertNull(text, WebAddress.of(text))
        assertEquals(emptyList<String>(), found("https://bank.example@other.example/"))
        assertEquals("nothing goes on behind a sign that nobody sees", listOf("https://example.org"), found("https://example.org\u202E/gro.other"))
        assertNull(WebAddress.of("https://example.org/" + "a".repeat(3_000)))
    }

    @Test fun aHostHasALetterOrADigit() {
        for (text in listOf("http://a", "http://-a.", "http://..9:80/x", "http://a-_.b:", "http://[::1]:80")) assertNotNull(text, WebAddress.of(text))
        for (text in listOf("http://.", "http://-._:80", "http://:80", "http://a:80:80", "http://[::1", "http://a[::1]")) assertNull(text, WebAddress.of(text))
    }

    @Test fun noSignOfTheHostIsWrittenInAnotherWay() {
        for (text in listOf("https://ex%61mple.org", "https://bank.example%40other.example/", "http://%6cocalhost")) assertNull(text, WebAddress.of(text))
        assertNotNull(WebAddress.of("https://example.org/a%20b?c=%40"))
    }

    @Test fun aPageOnTheComputerIsKnown() {
        for (text in listOf("http://localhost:3000", "http://LOCALHOST/a", "http://localhost./", "https://app.localhost", "http://127.0.0.1:8080/x", "http://127.1", "http://[::1]:3000", "http://0.0.0.0:80"))
            assertTrue(text, WebAddress.of(text)!!.isOnTheComputer)
        for (text in listOf("https://example.org/localhost", "https://localhost.example.org", "https://127.example.org", "https://127.0.0.1.example.org", "http://192.168.0.20"))
            assertFalse(text, WebAddress.of(text)!!.isOnTheComputer)
    }

    @Test fun thePersonReadsWhatWouldBeOpened() {
        val page = WebAddress.of("https://Example.org:8443/güneş?q=%2F#z")!!
        assertEquals("https://Example.org:8443/g%C3%BCne%C5%9F?q=%2F#z", page.shown)
        assertEquals("example.org", page.host)
        assertFalse(page.isOpenToOthers)
        assertTrue(WebAddress.of("HTTP://example.org")!!.isOpenToOthers)
    }

    /** Her answers can be long and full of beginnings of an address. */
    @Test(timeout = 5_000) fun aLongTextTakesNoLongTime() {
        assertEquals(emptyList<String>(), found("http".repeat(50_000)))
        assertEquals(20_000, found("https://example.org ".repeat(20_000)).size)
    }

    /** One word as long as a message can be. */
    @Test(timeout = 5_000) fun aLongWordTakesNoLongTime() {
        for (piece in listOf("http)", "http://)", "https://a.example/(", "http://]")) {
            val begin = piece.repeat(5_461 / piece.length)
            assertEquals(piece, emptyList<String>(), found(begin + ")".repeat(16_384 - begin.length)))
        }
        assertEquals(emptyList<String>(), found(("http://" + "a".repeat(2_000) + "@ ").repeat(50)))
    }

    @Test fun eachBracketIsCounted() {
        val page = "https://example.org/a"
        for ((text, address) in listOf("$page)))" to page, "$page(b))." to "$page(b)", "$page(b).)" to "$page(b)", "$page([b)])" to "$page([b)]", "$page[b]]!)" to "$page[b]", "$page((b)" to "$page((b)", "$page.(b)?)," to "$page.(b)", "$page)b)" to "$page)b"))
            assertEquals(text, listOf(address), found("see $text"))
    }

    @Test fun anAddressCanBeTooLong() {
        fun page(letters: Int) = "https://example.org/".padEnd(letters, 'a')
        assertEquals(listOf(2_048), found(page(2_048)).map { it.length })
        assertEquals(emptyList<String>(), found(page(2_049)))
        assertEquals("the one behind it is found all the same", listOf("https://example.org/b"), found(page(3_000) + "/https://example.org/b"))
    }
}
