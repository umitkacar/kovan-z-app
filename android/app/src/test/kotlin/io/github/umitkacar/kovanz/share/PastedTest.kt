package io.github.umitkacar.kovanz.share

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the clipboard, the keyboard and other apps hand to a field. Any app can fill the clipboard. */
@RunWith(RobolectricTestRunner::class)
class PastedTest {
    private val own = "io.github.umitkacar.kovanz.debug"
    private fun words(words: String) = Pasted.of(ClipData.newPlainText("", words), own)
    private fun files(vararg all: String) = Pasted.of(ClipData.newRawUri("", Uri.parse(all[0])).apply { all.drop(1).forEach { addItem(ClipData.Item(Uri.parse(it))) } }, own)

    @Test fun onlyWhatAnotherAppHasIsAFile() {
        val pasted = files("content://com.example.photos/1", "file:///data/data/$own/files/pairing", "content://$own.given/given/a/x.pdf", "content://0@$own.given/given/a/x.pdf", "android.resource://$own/1")
        assertEquals(listOf("content://com.example.photos/1"), pasted.files.map(Uri::toString))
        assertEquals(4 to "", pasted.refused to pasted.words)
    }

    @Test fun anAddressOfThePageIsWords() {
        assertEquals("https://example.org/bees", files("https://example.org/bees").words)
        val named = ClipData("", arrayOf("text/plain"), ClipData.Item("Bees", null, Uri.parse("https://example.org/bees")))
        assertEquals("Bees" to 0, Pasted.of(named, own).let { it.words to it.refused })
    }

    /** An intent is not opened, and nothing is made of it. */
    @Test fun anythingElseIsNothing() {
        val pasted = Pasted.of(ClipData.newIntent("", Intent(Intent.ACTION_VIEW)), own)
        assertEquals(Triple("", 0, 0), Triple(pasted.words, pasted.files.size, pasted.refused))
    }

    @Test fun noSignIsHiddenAndTheBlanksStay() {
        assertEquals(" look    here ", words(" look" + String(Character.toChars(0xE0041)) + "\u200B\u202E\u0007here ").words)
        assertEquals("one\ntwo\nthree", words("one\r\ntwo\rthree").words)
    }

    /** What stood before a pasted command was taken away, so it is the beginning when the words leave. */
    @Test fun aPastedCommandLeavesAsAQuotation() {
        val pasted = Pasted.commandsIn("/clear now\n!rm x")
        assertEquals(listOf("/clear", "!rm"), pasted)
        assertEquals("> /clear now", Pasted.leaving("/clear now", pasted))
        assertEquals("> !rm x", Pasted.leaving(" \n!rm x", pasted))
        for (own in listOf("/compact", "see /clear", "> /clear", "look")) assertEquals("typed, or no command", own, Pasted.leaving(own, pasted))
    }

    /** Not only the first word of it: each line can become the first one. */
    @Test fun everyCommandInItIsRemembered() {
        for ((all, rest) in listOf("Note:\n!rm x" to "!rm x", "see /clear" to "/clear", "Note:!rm x" to "!rm x", "run ! rm x" to "! rm x", "run ! rm x" to "!rm x", "a ＃remember it" to "＃remember it", "!!rm x" to "!rm x", "> /clear\n!rm x" to "!rm x", "> !rm x" to "!rm x", "a !touch-a-very-long-name" to "!touch-a-very-long-name"))
            assertEquals(all, "> $rest", Pasted.leaving(rest, Pasted.commandsIn(all)))
        assertEquals("whoever takes the sign of the quotation away means it", "/clear", Pasted.leaving("/clear", Pasted.commandsIn("> /clear", isOurs = true)))
        assertEquals("but not the next line", listOf("!rm"), Pasted.commandsIn("> /clear\n!rm x", isOurs = true))
        for (own in listOf("/compact A / B", "/compact see https://example.org/com", "/compact and/or")) assertEquals("typed before what was pasted", own, Pasted.leaving(own, Pasted.commandsIn(own.substringAfter(' '))))
        assertEquals(emptyList<String>(), Pasted.commandsIn("look! a/b, me@example.org, 1/2"))
        assertEquals("no end of signs makes no end of words", true, Pasted.commandsIn("/".repeat(100_000)).size <= 13)
    }

    /** What a finger has marked by staying there is not given away for it. */
    @Test fun aSentenceGoesInWhereTheCursorStands() {
        for ((before, marked, after) in listOf(
            Triple("", TextRange(0), "Go on.|"), Triple("First", TextRange(5), "First Go on.|"), Triple("First ", TextRange(6), "First Go on.|"), Triple("then", TextRange(0), "Go on.| then"),
            Triple("First then", TextRange(6), "First Go on.| then"), Triple("First then", TextRange(5), "First Go on.| then"), Triple("First then", TextRange(0, 5), "First Go on.| then"), Triple("First then", TextRange(5, 0), "First Go on.| then"), Triple("a\nb", TextRange(1), "a Go on.|\nb"),
        )) {
            var there = before
            val mine = FieldWords({ there }, { there = it })
            mine.field.edit { selection = marked }
            mine.puts("Go on.")
            assertEquals("$before $marked", after, mine.field.run { text.replaceRange(selection.start, selection.end, "|").toString() })
            assertEquals("it is written at once", after.replace("|", ""), there)
        }
    }

    /** A key and the tap on the button can come before the field is looked at. The words that were sent stay away. */
    @Test fun theLastKeyIsWrittenOnce() = runBlocking {
        var there by mutableStateOf("ab")
        val mine = FieldWords({ there }, { there = it })
        val work = launch { mine.keep() }
        repeat(9) { yield() }
        mine.field.edit { append("c") }
        // The field has said it, and whoever listens has not come to it yet.
        Snapshot.sendApplyNotifications()
        mine.written()
        assertEquals("abc", there)
        there = ""
        repeat(9) { Snapshot.sendApplyNotifications(); yield() }
        assertEquals("the sent words stay away", "" to "", there to mine.field.text.toString())
        work.cancel()
    }

    @Test fun noMessageBeginsLikeACommand() {
        for (command in listOf("!touch rung", "/clear", "#remember", "@/etc/passwd", "& do it elsewhere", "！touch", "＆ do it")) {
            for (before in listOf("", "  ", "\n", "\u200B")) for (blank in listOf("", "\n\n", "\u200B", "\uFEFF ")) assertEquals("> $command" to true, words(blank + command).wordsBehind(before))
            assertEquals("behind words it is none", command to false, words(command).wordsBehind("look at "))
        }
        assertEquals("look!" to false, words("look!").wordsBehind(""))
    }
}
