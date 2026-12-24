package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.talk.TalkMemory.KeptFile
import io.github.umitkacar.kovanz.talk.TalkMemory.Note
import io.github.umitkacar.kovanz.talk.TalkMemory.Outgoing
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The phone's memory of a talk, case by case as TalkMemoryTests of the iPhone app at 38a59a30. */
@RunWith(RobolectricTestRunner::class)
class TalkMemoryTest {
    @get:Rule val place = TemporaryFolder()
    private val folder get() = File(place.root, "talk")
    private val memory get() = TalkMemory(folder)
    private val day = 86_400_000L

    /** A pasted command stays one that nobody typed. */
    @Test fun whatWasPastedSurvivesANewStart() {
        val note = Note(draft = "see /clear", outgoing = Outgoing("and !rm", pasted = listOf("!rm")), pasted = listOf("/clear"))
        assertTrue(memory.save(note, "a"))
        assertEquals(note, TalkMemory(folder).load("a"))
    }

    /** Its folder goes with a new task, and so does the one of the task that may have been made. */
    @Test fun aNewTaskSurvivesANewStart() {
        val note = Note(draft = "build it", project = "garden", outgoing = Outgoing("build it", tried = true, pasted = listOf("!rm"), project = "shop"), next = "and this")
        assertTrue(memory.save(note, "new task"))
        assertEquals(note, TalkMemory(folder).load("new task"))
    }

    @Test fun aDraftSurvivesANewStart() {
        val note = Note("s1", "i9", "Şu işi bitir, sonra\nİzmir notlarını yaz 🐝", Outgoing("gönder", files = listOf(KeptFile(UUID.randomUUID(), "Bahçe.jpg", FileKind.JPEG))),
            listOf(KeptFile(UUID.randomUUID(), "notlar.txt", FileKind.TEXT)), missing = 2)
        assertTrue(memory.save(note, "pin-1/100"))
        assertEquals(note, TalkMemory(folder).load("pin-1/100"))
    }

    @Test fun anotherRunOfTheSameAgentFindsNothing() {
        assertTrue(memory.save(Note(draft = "for the first one"), "pin-1/100"))
        assertEquals(Note(), memory.load("pin-1/200"))
    }

    @Test fun anEmptyNoteLeavesNoFile() {
        assertTrue(memory.save(Note(), "a"))
        assertFalse(folder.exists())
        assertTrue(memory.save(Note(draft = "x"), "a"))
        assertTrue(memory.save(Note(), "a"))
        assertEquals(emptyList<String>(), folder.list().orEmpty().toList())
    }

    @Test fun theFolderNamesNoAgentAndKeepsNoHalfFile() {
        assertTrue(memory.save(Note(draft = "x"), "secret-project/7"))
        assertTrue(memory.save(Note(draft = "y"), "secret-project/7"))
        val names = folder.list().orEmpty()
        assertEquals(1, names.size)
        assertTrue(names[0], Regex("[0-9a-f]{64}[.]json").matches(names[0]))
    }

    @Test fun unpairForgetsEverything() {
        assertTrue(memory.save(Note(draft = "x"), "a"))
        assertTrue(memory.save(Note(draft = "y"), "b"))
        assertTrue(memory.clear())
        assertFalse(folder.exists())
        assertEquals(Note(), memory.load("a"))
        assertTrue("nothing there is also forgotten", memory.clear())
    }

    @Test fun aPageThatIsStillOpenCannotWriteItsDraftBack() {
        val open = memory
        assertTrue(open.save(Note(draft = "x"), "a"))
        assertTrue(memory.clear())
        assertFalse(open.save(Note(draft = "x"), "a"))
        assertFalse(folder.exists())
        assertTrue(memory.save(Note(draft = "of the next pairing"), "a"))
    }

    @Test fun onlyOldNotesArePruned() {
        val now = 1_800_000_000_000L
        assertTrue(memory.save(Note(draft = "old"), "old", now - 31 * day))
        assertTrue(memory.save(Note(draft = "new"), "new", now - 29 * day))
        val damaged = File(folder, "damaged.json").apply { writeText("{") }
        memory.prune(nowMs = now)
        assertEquals(Note(), memory.load("old"))
        assertEquals("new", memory.load("new").draft)
        assertTrue("what cannot be read is not judged", damaged.exists())
    }

    @Test fun aNoteThatCannotBeReadIsNotReplaced() {
        val note = Note(draft = "first", outgoing = Outgoing("on its way"))
        assertTrue(memory.save(note, "a"))
        val file = folder.listFiles()!!.single()
        assertTrue(file.setReadable(false))
        assumeFalse("this user may read everything", file.canRead())
        assertThrows(TalkMemory.Unreadable::class.java) { memory.load("a") }
        assertFalse(memory.save(Note(draft = "second"), "a"))
        assertFalse("an empty note does not remove it either", memory.save(Note(), "a"))
        assertTrue(file.setReadable(true))
        assertEquals(note, memory.load("a"))
    }

    @Test fun aFailedSaveSaysSo() {
        folder.writeText("") // a file stands where the folder should be
        assertFalse(memory.save(Note(draft = "x"), "a"))
    }
}
