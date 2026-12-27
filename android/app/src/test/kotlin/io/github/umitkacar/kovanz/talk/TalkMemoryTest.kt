package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.Keep
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.several.SeveralMemory
import io.github.umitkacar.kovanz.talk.TalkMemory.AtTheComputer
import io.github.umitkacar.kovanz.talk.TalkMemory.KeptFile
import io.github.umitkacar.kovanz.talk.TalkMemory.Note
import io.github.umitkacar.kovanz.talk.TalkMemory.Outgoing
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    /** What the computer has said of it as well: an app that begins without a network shows that. */
    @Test fun whatTheComputerKeepsSurvivesANewStart() {
        val message = Outgoing("run the tests", tried = true, files = listOf(KeptFile(UUID.randomUUID(), "plan.pdf", FileKind.PDF)), pasted = listOf("!rm"), keep = Keep("[Saat 14:38, son sözlerinizden önce yazıldı]", 1_797_801_040_000, talk = "s-1"), sentMs = 1_797_801_049_282, pairing = "0123456789abcdef", steadyMs = 77_000, late = "[Saat 14:38, belki son sözlerinizden önce yazıldı]", start = 12)
        val note = Note(outgoing = Outgoing("and then", keep = Keep("[x]", 0, always = true), sentMs = 5), kept = Kept.Why.entries.map { AtTheComputer(message.copy(id = UUID.randomUUID()), 7, back = it, isKnown = it != Kept.Why.UNCERTAIN, name = if (it == Kept.Why.LATE) "ada" else null) } + AtTheComputer(message, 9, Refusal.Why.QUESTION) + AtTheComputer.unknown(message).copy(isWanted = true) + AtTheComputer.cutOff(message), mayBeRead = true)
        assertTrue(memory.save(note, "a"))
        assertEquals(note, TalkMemory(folder).load("a"))
    }

    /** Her talk may have written something newer since the Inbox has read the note. */
    @Test fun aNameChangesNothingElse() {
        val message = Outgoing("run the tests", tried = true, keep = Keep("[x]", 0), sentMs = 5)
        val late = AtTheComputer(message, 7, back = Kept.Why.LATE)
        assertTrue(memory.save(Note(draft = "still writing", kept = listOf(late)), "a"))
        val old = memory
        assertEquals(listOf(late), old.kept())
        assertTrue(memory.change(message.id, late.copy(back = Kept.Why.ENDED)))
        assertTrue(old.names(message.id, "ada"))
        assertEquals(Note(draft = "still writing", kept = listOf(late.copy(back = Kept.Why.ENDED, name = "ada"))), memory.load("a"))
        // Nothing can be written now, and nothing has to be.
        assertTrue(File(folder, folder.listFiles()!!.single().name + ".next/x").mkdirs())
        assertTrue("the same name", old.names(message.id, "ada"))
        assertFalse("another one", old.names(message.id, "eve"))
        assertTrue(File(folder, folder.listFiles()!!.single { it.isDirectory }.name).deleteRecursively())
        assertTrue(memory.change(message.id, late.copy(back = null)))
        assertTrue(old.names(message.id, "ada"))
        assertEquals("one that waits by now has none", listOf(late.copy(back = null)), memory.kept())
        assertTrue(memory.change(message.id, null))
        assertFalse("one that is gone stays gone", old.names(message.id, "ada"))
        assertEquals(Note(draft = "still writing"), memory.load("a"))
    }

    /** What the person has decided stands above a name. */
    @Test fun aNameTakesNoWishAway() {
        val message = Outgoing("run the tests", tried = true, keep = Keep("[x]", 0, talk = "s-1"), sentMs = 5)
        val wanted = AtTheComputer.unknown(message).copy(isWanted = true)
        assertTrue(memory.save(Note(kept = listOf(wanted)), "a"))
        assertTrue(memory.names(message.id, "ada"))
        assertEquals(listOf(wanted.copy(name = "ada")), memory.kept())
    }

    /** The computer was asked while the person held everything. What it says of one that waits is older than the wish. */
    @Test fun anAnswerFromBeforeTheWishDoesNotTakeItAway() {
        val message = Outgoing("run the tests", tried = true, keep = Keep("[x]", 0, talk = "s-1"), sentMs = 5)
        val was = AtTheComputer(message, 7)
        assertTrue(memory.save(Note(kept = listOf(was)), "a"))
        assertTrue(memory.wants(message.id))
        assertTrue(memory.change(message.id, was, was.copy(untilMs = 8)))
        assertEquals(listOf(was.copy(untilMs = 8, isWanted = true)), memory.kept())
        assertTrue("the computer has answered to the wish", memory.change(message.id, memory.kept().single(), was))
        assertEquals(listOf(was), memory.kept())
        val late = was.copy(back = Kept.Why.LATE)
        assertTrue(memory.change(message.id, was, late))
        assertTrue(memory.wants(message.id))
        assertEquals("it is back, and nobody has to ask", listOf(late), memory.kept())
    }

    /** The phone went dark in the middle of a writing: no page shows these words, and no unpairing may be needed to be rid of them. */
    @Test fun aHalfWrittenNoteDoesNotStay() {
        assertTrue(memory.save(Note(draft = "whole"), "a"))
        val half = File(folder, folder.listFiles()!!.single().name + ".next")
        half.writeText("private wor")
        memory.prune()
        assertEquals(listOf(false, "whole"), listOf(half.exists(), memory.load("a").draft))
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

    /** It names no agent and stands in no note, and private words can be in it as in every draft. */
    @Test fun whatIsBeingWrittenToSeveralGoesAsEveryDraft() {
        val now = 1_800_000_000_000L
        fun saved(name: String, ageDays: Int) = File(folder, "$name.beside").setLastModified(now - ageDays * day)
        SeveralMemory(memory).saveDraft("private words")
        assertTrue(saved("several-draft", 29))
        memory.prune(nowMs = now)
        assertEquals("private words", SeveralMemory(memory).loadDraft())
        assertTrue(memory.saveBeside("several", "a message that somebody may have"))
        assertTrue(memory.saveBeside("answers", "what was answered"))
        assertTrue(memory.saveBeside("several-hidden", "{damaged"))
        for (name in listOf("several-draft", "several-hidden", "several", "answers")) assertTrue(saved(name, 31))
        memory.prune(nowMs = now)
        assertEquals("", SeveralMemory(memory).loadDraft())
        assertEquals("the others have a time of their own", listOf("answers.beside", "several.beside"), folder.list().orEmpty().sorted())
    }

    /** The disk refuses. Whoever reads it in this run of the app has it all the same, until the computer is unpaired. */
    @Test fun whatTheDiskRefusesIsRememberedAndGoesWithThePairing() {
        assertTrue(memory.saveBeside("several", "old"))
        val inTheWay = File(folder, "several.beside.next").also { assertTrue(it.mkdir()) }
        fun onTheDisk() = File(folder, "several.beside").run { if (exists()) readText() else null }
        assertFalse(memory.saveBeside("several", "nobody asked to hold it"))
        assertEquals("old" to true, TalkMemory(folder).loadBeside("several") to memory.writesBeside("several"))
        assertFalse(memory.keepsBeside("several", "new"))
        assertEquals(listOf("new", "old", null), listOf(TalkMemory(folder).loadBeside("several"), onTheDisk(), memory.loadBeside("answers")))
        assertFalse(TalkMemory(folder).writesBeside("several"))
        assertTrue(inTheWay.delete())
        assertEquals("another one of the same folder brings it there", true to "new", TalkMemory(folder).writesBeside("several") to onTheDisk())
        assertTrue(inTheWay.mkdir())
        assertFalse(memory.keepsBeside("several", "newer"))
        assertNull("and one of another folder does not", TalkMemory(File(place.root, "other")).loadBeside("several"))
        val before = memory
        assertTrue(memory.clear())
        assertNull("it goes with the pairing", memory.loadBeside("several"))
        assertFalse("and whoever is from before holds nothing", before.keepsBeside("several", "again"))
        assertNull(memory.loadBeside("several"))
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
