package io.github.umitkacar.kovanz.talk

import androidx.compose.ui.geometry.Offset
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.talk.GivenShelf.Trouble
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What a tap on a file of hers does, and where the file stands in the talk. */
@RunWith(RobolectricTestRunner::class)
class GivenShelfTest {
    @get:Rule val place = TemporaryFolder()
    private val scope = CoroutineScope(Dispatchers.Unconfined + Job())
    @After fun ends() = scope.cancel()

    private fun file(id: String, atMs: Long = 0, kind: FileKind = FileKind.TEXT, size: Long = 3) = GivenFile(id, "$id.txt", kind, size, "", atMs)
    private fun item(id: String, atMs: Long) = TalkItem(id, atMs, TalkItem.Who.AGENT, id, isCut = false, work = null, said = null)

    /** Every file waits until the test lets it come. */
    private val asked = mutableListOf<Pair<String, CompletableDeferred<GivenResult>>>()
    private val shelf = GivenShelf(object : GivenWay {
        override suspend fun given(file: GivenFile) = CompletableDeferred<GivenResult>().also { asked += file.id to it }.await()
        override suspend fun forgetGiven(id: String) = true
    }, scope)
    private fun comes(what: GivenResult = GivenResult.Here(byteArrayOf(1, 2, 3))) = asked.last().second.complete(what)

    @Test fun aTapBringsTheFileAndClosingLetsItGo() {
        shelf.tap(file("a"))
        assertEquals("a", shelf.loading)
        assertNull(shelf.shown)
        comes()
        assertNull(shelf.loading)
        assertEquals("a", shelf.shown!!.file.id)
        assertArrayEquals(byteArrayOf(1, 2, 3), shelf.shown!!.bytes)
        shelf.close()
        assertNull("nothing of it stays", shelf.shown)
    }

    @Test fun theLastTapCounts() {
        shelf.tap(file("a"))
        shelf.tap(file("b"))
        asked.first().second.complete(GivenResult.Here(ByteArray(0)))
        assertNull("the first one opens nothing any more", shelf.shown)
        assertEquals("b", shelf.loading)
        shelf.tap(file("b"))
        assertNull("a second tap lets it be", shelf.loading)
        comes()
        assertNull(shelf.shown)
        shelf.tap(file("c"))
        shelf.leave()
        comes()
        assertNull("whoever has left sees no file", shelf.shown)
    }

    @Test fun everyTroubleIsSaidOnItsOwnCardAndGoesWithTheNextTap() {
        val words = mapOf(GivenResult.Gone to Trouble.GONE, GivenResult.Busy to Trouble.BUSY, GivenResult.Broken to Trouble.BROKEN, GivenResult.NoAnswer to Trouble.NO_ANSWER)
        for ((result, trouble) in words) {
            shelf.tap(file("a"))
            comes(result)
            assertEquals(mapOf("a" to trouble), shelf.trouble)
            assertNull(shelf.loading)
        }
        shelf.tap(file("a"))
        assertTrue(shelf.trouble.isEmpty())
        comes()
        assertEquals("a", shelf.shown!!.file.id)
    }

    /** Whatever a computer says: more than this is not loaded at all. */
    @Test fun whatCannotBeShownIsNotAskedFor() {
        shelf.tap(file("large", size = GivenFile.LARGEST + 1))
        shelf.tap(file("film", kind = FileKind.OTHER))
        assertEquals(mapOf("large" to Trouble.NOT_SHOWN, "film" to Trouble.NOT_SHOWN), shelf.trouble)
        assertTrue(asked.isEmpty())
        shelf.tap(file("just", size = GivenFile.LARGEST))
        assertEquals("just", asked.single().first)
    }

    @Test fun aFileStandsWhereSheGaveIt() {
        fun keys(items: List<TalkItem>, files: List<GivenFile>, hasMore: Boolean = false) = TalkEntry.order(items, files, hasMore).map { it.key }
        val items = listOf(item("1", 10), item("2", 20))
        assertEquals(listOf("item 1", "given a", "item 2", "given b"), keys(items, listOf(file("b", 30), file("a", 15), file("b", 30))))
        assertEquals("in the same moment her words come first", listOf("item 1", "item 2", "given a"), keys(items, listOf(file("a", 20))))
        assertEquals(listOf("given a", "item 1", "item 2"), keys(items, listOf(file("a", 5))))
        assertEquals("it comes with the older part of the talk", listOf("item 1", "item 2"), keys(items, listOf(file("a", 5)), hasMore = true))
        assertEquals("she gave one and said nothing yet", listOf("given a"), keys(emptyList(), listOf(file("a", 5))))
    }

    @Test fun aLongTextComesInPiecesAndNothingIsLost() {
        val lines = (1..900).joinToString("\n") { "line $it" }
        val pieces = GivenInside.pieces(lines)
        assertTrue(pieces.size > 1 && pieces.all { it.length <= 2_000 })
        assertEquals("whole lines", lines, pieces.joinToString("\n"))
        val endless = "🐝".repeat(5_000) + "x"
        val parts = GivenInside.pieces(endless)
        assertEquals(endless, parts.joinToString(""))
        assertTrue("no sign is cut in two", parts.none { it.first().isLowSurrogate() || it.last().isHighSurrogate() })
        assertEquals("empty lines too", "\n\na\n", GivenInside.pieces("\n\na\n").single())
        assertTrue(GivenInside.pieces("").isEmpty())
    }

    /** Two fingers come near and go away again, many times: it is never smaller than the glass and never pushed past its edge. */
    @Test fun aPageThatIsEnlargedStaysOnTheGlass() {
        val lens = Lens(1080)
        for (i in 101..500) {
            lens.bring(i / 100f, Offset(700f, 300f))
            assertTrue("$i: ${lens.near} ${lens.left}", lens.near in 1f..5f && lens.left in 0f..1080 * (lens.near - 1) + 0.01f)
            lens.push(10_000f)
            lens.bring(lens.near / 3f, Offset(20f, 900f))
            lens.bring(1f, Offset(1000f, 5f))
            assertEquals("$i", 1f to 0f, lens.near to lens.left)
            lens.push(5f)
            assertEquals("a whole page has no side to go to", 0f, lens.left)
        }
        lens.bring(100f, Offset.Zero)
        assertEquals(5f, lens.near)
        assertEquals("the point under the fingers stays", 540f, Lens(1080).apply { bring(2f, Offset(540f, 0f)) }.left)
    }

    @Test fun herNotesReadLikeHerWordsAndTheRestKeepsItsColumns() {
        assertEquals("# Günaydın", (GivenInside.text("a.MD", "\uFEFF# Günaydın".toByteArray()) as GivenInside.Words).text)
        assertEquals(listOf("a,b\nc,d"), (GivenInside.text("a.csv", "a,b\r\nc,d".toByteArray()) as GivenInside.Letters).pieces)
        assertTrue("a long note is no page of words", GivenInside.text("a.md", ByteArray(100_001) { 'a'.code.toByte() }) is GivenInside.Letters)
    }

    /** One file at a time lies there, and none that was only looked at. */
    @Test fun theFolderHoldsOnlyTheOneThatIsShared() {
        val folder = GivenFolder(File(place.root, "given"))
        val first = folder.keep(file("a"), byteArrayOf(1))!!
        assertArrayEquals(byteArrayOf(1), first.readBytes())
        assertEquals("a.txt", first.name)
        val second = folder.keep(file("b"), byteArrayOf(2))!!
        assertFalse(first.exists())
        assertTrue(second.exists())
        folder.unnamed(byteArrayOf(3)).use { assertEquals(1, it.statSize) }
        assertEquals("the one for the reader has no name", listOf(second), File(place.root, "given").walk().filter { it.isFile }.toList())
        folder.clear()
        assertFalse(File(place.root, "given").exists())
        folder.clearOld()
        val lies = folder.keep(file("c"), byteArrayOf(4))!!
        val at = lies.lastModified()
        folder.clearOld(at + 3_599_000)
        assertTrue("another app may still read it", lies.exists())
        folder.clearOld(at + 3_601_000)
        assertFalse("after an hour it goes", lies.exists())
        val set = folder.keep(file("d"), byteArrayOf(5))!!
        folder.clearOld(set.lastModified() - 60_000)
        assertFalse("nobody knows how old it is when the clock was set back", set.exists())
        folder.clear()
        File(place.root, "given").writeText("no folder")
        assertNull("no room for it", GivenFolder(File(place.root, "given/inside")).keep(file("a"), byteArrayOf(1)))
    }
}
