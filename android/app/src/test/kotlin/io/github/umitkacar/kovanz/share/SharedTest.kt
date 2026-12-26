package io.github.umitkacar.kovanz.share

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What another app hands over. Any app can call, and put anything into it. */
@RunWith(RobolectricTestRunner::class)
class SharedTest {
    private val own = "io.github.umitkacar.kovanz.debug"
    private fun send(words: CharSequence? = null, title: String? = null, vararg files: String) = Intent(if (files.size > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND).apply {
        words?.let { putExtra(Intent.EXTRA_TEXT, it) }
        title?.let { putExtra(Intent.EXTRA_SUBJECT, it) }
        if (files.size > 1) putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(files.map(Uri::parse))) else files.firstOrNull()?.let { putExtra(Intent.EXTRA_STREAM, Uri.parse(it)) }
    }
    private fun of(intent: Intent) = Shared.of(intent, own)
    private fun words(words: String, title: String? = null) = of(send(words, title))!!.words

    @Test fun aPageOfABrowserComesWithItsName() {
        assertEquals("Bees\nhttps://example.org/bees", words("https://example.org/bees", "Bees"))
        assertEquals("the name stands in it already", "Bees https://example.org/bees", words("Bees https://example.org/bees", "Bees"))
        assertEquals("one\n\ntwo", words("  one\r\n\r\ntwo\n"))
        assertTrue("a name alone says nothing", of(send(title = "Bees"))!!.isEmpty)
    }

    /** An agent would read what the person does not see. */
    @Test fun noSignIsHidden() {
        val hidden = String(Character.toChars(0xE0041)) + "\u200B\u202E\u0007"
        val seen = words("look${hidden}here")
        assertEquals("look    here", seen)
        assertEquals("a family stays one", "👨‍👩‍👧", words("👨‍👩‍👧"))
    }

    /** "!" would run in the shell of the agent, "/clear" would take her memory away. The sign of a quotation makes words of both. */
    @Test fun noWordsBeginLikeACommand() {
        for (command in listOf("!touch rung", "/clear", "#remember this", "@/etc/passwd", "& do it elsewhere", "！touch rung", "／clear", "＆ do it")) for (before in listOf("", " ", "\n\n", "\r\n \t\n", "\u200B", "\uFEFF\u2060", "\u202E\n\u200D", "\u2800", "\u00A0", "\u3164", "\u0301".repeat(2))) {
            val shared = of(send(before + command))!!
            assertTrue("$command: ${shared.words}", shared.words.startsWith("> ") && shared.words.endsWith(command) && shared.isQuoted)
        }
        assertEquals("the title comes first", "> /clear\nhttps://example.org", words("https://example.org", "/clear"))
        assertEquals("a cut one too", "> !" + "a".repeat(Shared.LONGEST - 1), words("!" + "a".repeat(9_000)))
        for (plain in listOf("look!", "https://example.org/#top", "one\n/clear", "> !touch rung", "a@example.org")) of(send(plain))!!.let { assertEquals(plain to false, it.words to it.isQuoted) }
        val shared = of(send("/clear"))!!
        assertEquals("quoted once, also when Android ends the app", shared, Shared.of(shared.kept()))
    }

    @Test fun ofALongTextTheBeginningComesAndIsCalledSo() {
        val whole = of(send("a".repeat(Shared.LONGEST)))!!
        assertEquals(Shared.LONGEST to false, whole.words.length to whole.isCut)
        val long = of(send("🐝".repeat(Shared.LONGEST + 1)))!!
        assertEquals("no letter is cut in two", "🐝".repeat(Shared.LONGEST), long.words)
        assertTrue(long.isCut)
        assertTrue("blanks too, for they were not looked at", of(send("a" + " ".repeat(500_000) + "b"))!!.isCut)
    }

    @Test fun onlyWhatAnotherAppHasIsTaken() {
        val good = "content://com.example.photos/1"
        val shared = of(send(null, null, good, "file:///data/data/$own/files/pairing", "content://$own.given/given/a/x.pdf", "content://0@$own.given/given/a/x.pdf", "content:///x", "https://example.org/x.pdf", "android.resource://$own/1"))!!
        assertEquals(listOf(good), shared.files.map(Uri::toString))
        assertEquals(6 to 1, shared.refused to shared.count)
        assertTrue(of(send(null, null, "file:///sdcard/x.pdf"))!!.run { isEmpty && refused == 1 })
    }

    @Test fun ofVeryManyTheFirstAreKeptAndTheOthersCounted() {
        val shared = of(send(null, null, *Array(500) { "content://com.example/$it" }))!!
        assertEquals(Triple(Shared.MOST, 500 - Shared.MOST, 500), Triple(shared.files.size, shared.more, shared.count))
    }

    @Test fun onceAndOnlyWhenItIsShared() {
        assertNull(of(Intent(Intent.ACTION_MAIN).putExtra(Intent.EXTRA_TEXT, "x")))
        assertNull(of(Intent(Intent.ACTION_VIEW, Uri.parse("kovan://pair?x"))))
        assertNull("out of the list of the last apps", of(send("x").addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
    }

    /** Other kinds of things in the places of the words and of the files. */
    @Test fun aBrokenOneEndsNothing() {
        val odd = of(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, 7).putExtra(Intent.EXTRA_STREAM, "content://a/1"))!!
        assertTrue(odd.isEmpty)
        val none = of(Intent(Intent.ACTION_SEND_MULTIPLE).putExtra(Intent.EXTRA_STREAM, Bundle()))!!
        assertTrue(none.isEmpty)
        assertTrue("in the place of the words", of(sent(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, Broken())))!!.isEmpty)
        // A kind of thing that only the other app knows: whoever asks for the file falls.
        val made = sent(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, Broken())).apply { setExtrasClassLoader(object : ClassLoader(null) { }) }
        val broken = of(made)!!
        assertEquals("nothing of it, and it is counted", true to 1, broken.isEmpty to broken.refused)
    }

    /** As it arrives here from the other app: nothing of it has been read yet. */
    private fun sent(intent: Intent): Intent = Parcel.obtain().let { intent.writeToParcel(it, 0); it.setDataPosition(0); Intent.CREATOR.createFromParcel(it) }

    /** Whoever reads it falls, as the app on the other side wants it. */
    class Broken : Parcelable {
        override fun describeContents() = 0
        override fun writeToParcel(to: Parcel, flags: Int) { }
        companion object {
            @JvmField val CREATOR = object : Parcelable.Creator<Broken> {
                override fun createFromParcel(from: Parcel): Broken = throw IllegalArgumentException("made to end the app")
                override fun newArray(size: Int) = arrayOfNulls<Broken>(size)
            }
        }
    }

    @Test fun itComesBackAsItWas() {
        val shared = Shared("two\nlines", true, listOf(Uri.parse("content://a/1"), Uri.parse("content://b/2")), 3, 1, true)
        assertEquals(shared, Shared.of(shared.kept()))
        assertNull(Shared.of(null as Bundle?))
        assertFalse(shared.isEmpty)
    }

    @Test fun theWordsOfTheIcon() {
        fun wish(name: String) = Intent("io.github.umitkacar.kovanz.wish.$name").setComponent(ComponentName("io.github.umitkacar.kovanz", "io.github.umitkacar.kovanz.Visit"))
        assertEquals(Wish.entries, Wish.entries.map { Wish.of(wish(it.name)) })
        assertNull(Wish.of(wish("SEND")))
        assertNull("by the door that is open to all", Wish.of(wish("NEW_TASK").setComponent(ComponentName("io.github.umitkacar.kovanz", "io.github.umitkacar.kovanz.MainActivity"))))
        assertNull("by no door", Wish.of(wish("NEW_TASK").setComponent(null)))
        assertNull(Wish.of(wish("NEW_TASK").addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
    }
}
