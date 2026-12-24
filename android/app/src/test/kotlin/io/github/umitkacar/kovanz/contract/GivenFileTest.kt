package io.github.umitkacar.kovanz.contract

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The files that an agent gave, as tests/contract/v2/talk.json and given.json have them. */
@RunWith(RobolectricTestRunner::class)
class GivenFileTest {
    private fun contract(name: String) = JSONObject(File(System.getProperty("kovanz.contract")!!, "$name.json").readText())
    private fun talk(change: (JSONObject) -> Unit = {}): TalkPage {
        val reply = contract("talk").getJSONObject("reply")
        change(reply.getJSONObject("body").getJSONObject("data"))
        return TalkPage.of(Reply.read(reply.getInt("status"), reply.getJSONObject("body").toString().toByteArray()))
    }
    private val file = talk().given!!.single()

    @Test fun theFileOfTheContract() {
        assertEquals(GivenFile("9d3c1f0a7b5e4d2c8a6f1e0b3c5d7f92", "Ders 2.pdf", FileKind.PDF, 184320, "4f8b1c7e2a9d3056b8c1e7f4a2d6095b3c8e1f7a4d2b6095c8e1f7a4d2b60953", 1797801040000), file)
        assertEquals("an older computer names none", null, talk { it.remove("given") }.given)
    }

    @Test fun theCallsOfTheContract() {
        val given = contract("given")
        val asks = given.getJSONObject("request")
        val get = Call.given(file.id)
        assertEquals(listOf(asks["method"], asks["path"], asks["query"]), listOf(get.method, get.path, get.query))
        assertTrue(get.bringsFile)
        val forgets = given.getJSONObject("forget").getJSONObject("request")
        val post = Call.forgetGiven(file.id)
        assertEquals(listOf(forgets["method"], forgets["path"]), listOf(post.method, post.path))
        assertEquals(forgets.getJSONObject("body").toString(), JSONObject(String(post.body)).toString())
        assertFalse(post.bringsFile)
    }

    /** One that nobody can read takes neither the words nor the others with it. */
    @Test fun aFileThatCannotBeReadHidesNoOther() {
        val page = talk { data ->
            val good = data.getJSONArray("given").getJSONObject(0)
            fun with(key: String, value: Any?) = JSONObject(good.toString()).put(key, value)
            data.put("given", JSONArray(listOf(1, with("id", "../../talk"), with("id", null), with("sha256", "x"), with("size", -1), with("name", null), with("at_ms", null), good, with("kind", "film"))))
        }
        assertEquals(listOf(FileKind.PDF, FileKind.OTHER), page.given!!.map { it.kind })
        assertEquals("a kind of tomorrow has a name and no page", listOf(true, false), page.given.map { it.canBeShown })
        assertTrue(page.items.isNotEmpty())
        assertNull(talk { it.put("given", "no list") }.given)
    }

    @Test fun theNameOnTheDiskSaysWhatIsInIt() {
        fun disk(name: String, kind: FileKind) = file.copy(name = name, kind = kind).nameOnDisk
        assertEquals("Ders 2.pdf", file.nameOnDisk)
        assertEquals("photo.JPEG becomes the small ending", "photo.jpeg", disk("photo.JPEG", FileKind.JPEG))
        assertEquals("table.csv", disk("table.csv", FileKind.TEXT))
        assertEquals("a page that another app would run is a text", "page.html.txt", disk("page.html", FileKind.TEXT))
        assertEquals("install.apk.pdf", disk("install.apk", FileKind.PDF))
        assertEquals("-..-etc-passwd.txt", disk("/../etc/passwd", FileKind.TEXT))
        assertEquals("file.png", disk("...", FileKind.PNG))
        assertEquals("no name is hidden", "secret.txt", disk(".secret.txt", FileKind.TEXT))
        val long = disk("🐝".repeat(200) + ".pdf", FileKind.PDF)
        assertTrue("$long is a name that a disk takes", long.toByteArray().size <= 255 && long.endsWith("🐝.pdf"))
    }
}
