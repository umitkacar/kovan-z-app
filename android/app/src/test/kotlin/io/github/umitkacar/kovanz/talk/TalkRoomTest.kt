package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Pane.State
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Refusal.Why
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkItem.Who
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.contract.Work
import io.github.umitkacar.kovanz.talk.TalkRoom.Failure
import io.github.umitkacar.kovanz.talk.TalkRoom.Fate
import io.github.umitkacar.kovanz.talk.TalkRoom.Gate
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The talk with one agent, case by case as TalkRoomTests of the iPhone app at 38a59a30. The files: AttachingTest. */
@RunWith(RobolectricTestRunner::class)
class TalkRoomTest {
    /** One agent on a computer that keeps the rules of the contract: it types an id only once and remembers what became of it. */
    private class OneAgent : TalkWay {
        val typed = mutableListOf<String>()
        var asked = 0
        private val results = mutableMapOf<UUID, SayResult>()
        private var items = listOf<TalkItem>()
        private var record = "r1"
        val next = mutableListOf<SayResult>()
        /** Said before the message is looked up, as the computer does it with a signature that it does not take. */
        val refusals = mutableListOf<SayResult>()
        var loseAnswers = 0
        var trouble: TalkRead? = null
        var pageSize = 100
        var doing: Work? = null
        var saysChanged = true
        /** Holds a reading on its way. */
        var slow: CompletableDeferred<Unit>? = null
        /** Holds the next message on its way. */
        var hold: CompletableDeferred<Unit>? = null

        fun add(text: String, who: Who = Who.AGENT, said: UUID? = null) { items = items + TalkItem("$record-${items.size}", 0, who, text, false, null, said) }
        fun newRecord(name: String) { record = name; items = emptyList() }
        private fun page(some: List<TalkItem>, more: Boolean = false) = TalkRead.Page(TalkPage(record, "$record:${items.size}", some, more, doing))

        override suspend fun latest(agent: AgentId): TalkRead { yield(); return trouble ?: page(items.takeLast(pageSize), items.size > pageSize) }
        override suspend fun newer(agent: AgentId, cursor: String): TalkRead {
            yield()
            slow?.await()
            trouble?.let { return it }
            val (of, count) = cursor.split(":")
            if (of != record) return if (saysChanged) TalkRead.Changed else page(items)
            return page(items.drop(count.toInt()))
        }
        override suspend fun older(agent: AgentId, item: String): TalkRead {
            val before = items.takeWhile { it.id != item }
            return page(before.takeLast(pageSize), before.size > pageSize)
        }
        /** Every try that was to reach her in the middle of her work. */
        val now = mutableListOf<String>()
        val taps = mutableListOf<Tap>()
        /** Then she takes nothing that does not say so. */
        var isAtWork = false
        /** Holds the next message before the computer has heard of it. */
        var line: CompletableDeferred<Unit>? = null
        override suspend fun sayNow(text: String, agent: AgentId, id: UUID, files: List<UUID>, tap: Tap): SayResult { now += text; taps += tap; return hears(text, id, isNow = true) }
        override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult = hears(text, id, isNow = false)
        private suspend fun hears(text: String, id: UUID, isNow: Boolean): SayResult {
            asked += 1
            yield()
            line?.await()
            refusals.removeFirstOrNull()?.let { return it }
            if (id !in results) {
                next.removeFirstOrNull()?.let { return it }
                if (isAtWork && !isNow) return SayResult.NotReady(Why.WORKING)
                typed += text
                results[id] = SayResult.Sent
            }
            hold?.await()
            if (loseAnswers > 0) { loseAnswers -= 1; return SayResult.NoAnswer }
            return results.getValue(id)
        }
    }

    @get:Rule val place = TemporaryFolder()
    private val folder get() = File(place.root, "talk")
    private val her = OneAgent()
    private val agent = AgentId("1.2.3", "70.99")
    private fun reach(refusal: Why? = null, asks: Boolean = false, agent: AgentId? = this.agent) = Reach(agent, true, refusal, asks, null, emptyList())
    private fun room(state: State = State.IDLE) = TalkRoom(agent, her, TalkMemory(folder), { 5_000L }).also { it.update(reach(), state) }
    private fun ids(room: TalkRoom) = room.reading.items.map { it.id }

    /** A computer that keeps nothing cannot say what became of it, and once more now would be a command that nobody means any more. */
    @Test fun aCommandWhoseAnswerWasLostIsADoubtAtTheNextVisit() = runBlocking {
        val room = room()
        room.look()
        room.draft = "/clear"
        her.next += SayResult.NoAnswer
        room.send()
        assertEquals(Fate.Unsure, room.fate)
        room.isVisitedAnew()
        repeat(3) { room.look() }
        assertEquals("nobody types it", Fate.Uncertain to emptyList<String>(), room.fate to her.typed)
        assertEquals("nor is it a draft by itself", "", room.draft)
        room.takeBack()
        assertEquals("/clear" to null, room.draft to room.outgoing)
    }

    // In the middle of her work

    private fun atWork(asks: Boolean = false) = reach(asks = asks).copy(takesNow = true)
    /** The message waits for the end of her work, and she could take it now. */
    private suspend fun waiting(words: String): TalkRoom = room(State.WORKING).apply {
        look()
        draft = words
        send()
        assertEquals(Fate.Waiting(Why.WORKING), fate)
        assertFalse("this computer does not say that it can", canSendNow)
        update(atWork(), State.WORKING)
    }

    /** A look can be on its way when the person taps, and the message waits for the end of it. */
    @Test fun aNowCountsFromTheTapAndNotFromTheCall() = runBlocking {
        var steady = 5_000L
        val room = TalkRoom(agent, her, TalkMemory(folder), { 5_000L }, steadyMs = { steady }).also { it.update(reach(), State.WORKING) }
        room.look()
        room.draft = "stop at the third"
        room.send()
        room.update(atWork(), State.WORKING)
        her.slow = CompletableDeferred()
        val look = launch { room.look() }
        yield()
        val tap = launch { room.sendNow() }
        yield()
        steady += 60_000
        her.slow!!.complete(Unit)
        listOf(look, tap).forEach { it.join() }
        assertEquals(listOf(Tap(5_000)), her.taps)
    }

    @Test fun aMessageGoesInTheMiddleOfHerWorkOnlyWhenThePersonSaysSo() = runBlocking {
        val room = waiting("stop at the third")
        assertTrue(room.canSendNow)
        room.look()
        assertEquals("by itself it waits as before", emptyList<String>(), her.typed)
        room.sendNow()
        assertEquals(Fate.Sent to false, room.fate to room.canSendNow)
        room.sendNow()
        assertEquals("once", listOf("stop at the third") to listOf("stop at the third"), her.typed to her.now)
        her.add("stop at the third", Who.ME, room.outgoing!!.id)
        room.look()
        room.draft = "and then rest"
        room.send()
        room.look()
        assertEquals("the word was for the one message", Fate.Waiting(Why.WORKING) to 1, room.fate to her.typed.size)
    }

    @Test fun theTapAndItsOwnTryAtTheSameMomentAreOneMessage() = runBlocking {
        val room = waiting("the blue one")
        listOf(launch { room.look() }, launch { room.sendNow() }, launch { room.sendNow() }).forEach { it.join() }
        assertEquals(1 to listOf("the blue one"), her.asked to her.typed)
        assertEquals("only while it waits", Fate.Sent to false, room.fate to room.canSendNow)
    }

    /** The reason stands where the button would stand, and nowhere else. */
    @Test fun whyItCannotGoNowIsSaidOnlyWhereItWouldGo() = runBlocking {
        val fails = reach().copy(notNow = Reach.NotNow.FAILS)
        val room = room(State.WORKING)
        room.look()
        room.update(fails, State.WORKING)
        assertNull("no message waits", room.whyNotNow)
        room.draft = "stop at the third"
        room.send()
        assertEquals(Reach.NotNow.FAILS to false, room.whyNotNow to room.canSendNow)
        room.sendNow()
        assertEquals("nothing is tried", Fate.Waiting(Why.WORKING) to 0, room.fate to her.asked)
        for ((what, one) in listOf(
            "she takes it" to (fails.copy(takesNow = true) to State.WORKING), "she rests" to (fails to State.IDLE), "she asks" to (fails.copy(asks = true) to State.WORKING),
            "nobody can type" to (fails.copy(refusal = Why.SPLIT) to State.WORKING), "the computer says nothing" to (reach() to State.WORKING), "she is gone" to (null to State.WORKING),
        )) {
            room.update(one.first, one.second)
            assertNull(what, room.whyNotNow)
        }
        room.update(fails, State.WORKING)
        assertEquals(Reach.NotNow.FAILS, room.whyNotNow)
        room.takeBack()
        assertNull("it was taken back", room.whyNotNow)
        // A command never goes now, so her version is not the reason.
        room.draft = "/clear"
        room.send()
        assertEquals(Fate.Waiting(Why.WORKING) to null, room.fate to room.whyNotNow)
    }

    @Test fun aCommandIsNoMessageForTheMiddleOfHerWork() = runBlocking {
        val room = waiting("/clear")
        assertFalse(room.canSendNow)
        room.sendNow()
        assertEquals(Fate.Waiting(Why.WORKING) to 0, room.fate to her.asked)
    }

    @Test fun nowNeverAnswersAQuestion() = runBlocking {
        val room = waiting("go on")
        for (state in listOf(State.BLOCKED, State.WORKING)) {
            room.update(atWork(asks = true), state)
            assertFalse("$state", room.canSendNow)
            room.sendNow()
        }
        room.update(atWork(), State.WORKING)
        room.look()
        assertEquals(Fate.Waiting(Why.WORKING) to 0, room.fate to her.asked)
        // It comes up between the glass and the computer: that says no, and the word is used up.
        her.next += SayResult.NotReady(Why.QUESTION)
        room.sendNow()
        assertEquals(Fate.Waiting(Why.QUESTION), room.fate)
        room.look()
        assertEquals("she works on, and it waits for a new word", Triple(emptyList<String>(), Fate.Waiting(Why.WORKING), true), Triple(her.typed, room.fate, room.canSendNow))
    }

    /** The finger came down while the page was still reading, and with that reading came the question. */
    @Test fun aQuestionThatComesBehindTheTapTakesTheWordBack() = runBlocking {
        val room = waiting("yes, all of them")
        val slow = CompletableDeferred<Unit>().also { her.slow = it }
        val look = launch { room.look() }
        yield()
        val tap = launch { room.sendNow() }
        yield()
        assertFalse("it was heard", room.canSendNow)
        room.update(atWork(asks = true), State.BLOCKED)
        slow.complete(Unit)
        look.join()
        tap.join()
        assertEquals(Fate.Waiting(Why.QUESTION) to 0, room.fate to her.asked)
        room.update(atWork(), State.WORKING)
        room.look()
        assertEquals("the old tap is over", Fate.Waiting(Why.WORKING) to 0, room.fate to her.asked)
        assertTrue(room.canSendNow)
    }

    /** The page went away before the message had left. What the person wanted then is no wish for later. */
    @Test fun aTapThatDidNotLeaveIsNotKeptForLater() = runBlocking {
        val room = waiting("one more thing")
        val slow = CompletableDeferred<Unit>().also { her.slow = it }
        val look = launch { room.look() }
        yield()
        val tap = launch { room.sendNow() }
        yield()
        assertFalse("it was heard", room.canSendNow)
        tap.cancelAndJoin()
        slow.complete(Unit)
        look.join()
        room.look()
        assertEquals(Triple(Fate.Waiting(Why.WORKING), 0, true), Triple(room.fate, her.asked, room.canSendNow))
    }

    /** Somebody else's words stand in her queue, or the tap came too late: the computer says it to a now as well. */
    @Test fun workingIsAnAnswerToNowToo() = runBlocking {
        val room = waiting("later, then")
        her.next += SayResult.NotReady(Why.WORKING)
        room.sendNow()
        assertEquals(Fate.Waiting(Why.WORKING), room.fate)
        room.look()
        assertEquals("it goes on waiting and does not hurry by itself", emptyList<String>(), her.typed)
        assertTrue("the person may say so once more", room.canSendNow)
        room.update(reach(), State.IDLE)
        room.look()
        assertEquals("at rest it goes as any other", 1 to 1, her.typed.size to her.now.size)
    }

    /** The button stands there again as if nobody had pressed it. So the page says that the press was heard. */
    @Test fun aPressThatDoesNothingIsSaid() = runBlocking {
        val room = waiting("later, then")
        val id = room.outgoing!!.id
        assertNull(room.didNotGo)
        her.next += SayResult.NotReady(Why.WORKING)
        room.sendNow()
        assertEquals(id, room.didNotGo)
        her.isAtWork = true
        room.look()
        assertEquals("there is time to read it", id, room.didNotGo)
        // A draft came into her field: that is said in its own words, and the button is gone.
        her.next += SayResult.NotReady(Why.DRAFT)
        room.sendNow()
        assertNull(room.didNotGo)
        room.look()
        her.next += SayResult.NotReady(Why.WORKING)
        room.sendNow()
        assertEquals(id, room.didNotGo)
        room.update(atWork().copy(takesNow = false), State.IDLE)
        assertNull("she rests, and it goes by itself", room.didNotGo)
        room.update(atWork(), State.WORKING)
        room.sendNow()
        assertEquals(Fate.Sent to null, room.fate to room.didNotGo)
    }

    /** A look had the message in its hand when the finger came down, or asked again behind a lost answer. A no is a no for both. */
    @Test fun aNoToALookUsesTheTapUpToo() = runBlocking {
        val room = waiting("later, then")
        her.next += SayResult.NotReady(Why.WORKING)
        listOf(launch { room.look() }, launch { room.sendNow() }).forEach { it.join() }
        assertEquals("one tap, one try", Fate.Waiting(Why.WORKING) to 1, room.fate to her.asked)
        her.next += listOf(SayResult.NoAnswer, SayResult.NotReady(Why.WORKING))
        room.sendNow()
        assertEquals(Fate.Unsure, room.fate)
        repeat(3) { room.look() }
        assertEquals("nothing was typed, and it waits", Fate.Waiting(Why.WORKING) to 3, room.fate to her.asked)
        assertTrue(room.canSendNow)
    }

    /** The person taps and leaves at once. Whoever opens the talk again, to read, breaks off nothing: that was another moment. */
    @Test fun aTapThatWasBrokenOffHurriesNobodyLater() = runBlocking {
        val room = waiting("stop there")
        her.isAtWork = true
        her.line = CompletableDeferred()
        val tap = launch { room.sendNow() }
        while (her.asked == 0) yield()
        tap.cancelAndJoin()
        assertEquals("nobody knows whether it arrived", Fate.Unsure, room.fate)
        her.line = null
        room.look()
        assertEquals("the computer had never heard of it", Triple(emptyList<String>(), Fate.Waiting(Why.WORKING), true), Triple(her.typed, room.fate, room.canSendNow))
        assertEquals("one tap, one try", 1, her.now.size)
    }

    @Test fun aMessageTakenBackBehindTheTapTakesTheWordAlong() = runBlocking {
        val room = waiting("the red one")
        val slow = CompletableDeferred<Unit>().also { her.slow = it }
        val look = launch { room.look() }
        yield()
        val tap = launch { room.sendNow() }
        yield()
        room.takeBack()
        room.draft = "when you are done"
        room.send()
        slow.complete(Unit)
        look.join()
        tap.join()
        assertEquals("nobody has said it of this one", Fate.Waiting(Why.WORKING) to 0, room.fate to her.asked)
    }

    @Test fun aLostAnswerToNowIsAskedForWithTheSameId() = runBlocking {
        val room = waiting("one more thing")
        her.isAtWork = true
        her.loseAnswers = 1
        room.sendNow()
        assertEquals(Fate.Unsure, room.fate)
        room.look()
        assertEquals("the second try only asks", listOf("one more thing") to 1, her.typed to her.now.size)
        assertEquals(Fate.Sent, room.fate)
    }

    // Writing

    @Test fun aMessageGoesToAReadyAgentAndDisappearsWhenItIsInTheTalk() = runBlocking {
        val room = room()
        room.look()
        room.draft = "  Şu işi bitir, İzmir'i de ekle \n"
        room.send()
        assertEquals(Fate.Sent, room.fate)
        assertEquals("", room.draft)
        her.add("Şu işi bitir, İzmir'i de ekle", Who.ME, room.outgoing!!.id)
        room.look()
        assertNull(room.outgoing)
        assertNull(room.fate)
        assertEquals(listOf("Şu işi bitir, İzmir'i de ekle"), her.typed)
    }

    /** What stood before it was taken away. That it was pasted is still known after the app was ended; what the person types stays a command. */
    @Test fun aPastedCommandNeverReachesHerAsOne() = runBlocking {
        val first = room()
        first.look()
        first.draft = "see /clear"
        first.hasPasted(listOf("/clear"))
        first.save()
        val room = room()
        room.look()
        assertEquals("see /clear", room.draft)
        room.draft = "/clear"
        room.send()
        assertEquals(listOf("> /clear"), her.typed)
        her.add("> /clear", Who.ME, room.outgoing!!.id)
        room.look()
        room.draft = "/clear"
        room.send()
        assertEquals("typed", listOf("> /clear", "/clear"), her.typed)
    }

    @Test fun aMessageThatComesBackStillKnowsWhatWasPasted() = runBlocking {
        for (isEnded in listOf(false, true)) {
            val first = room(State.WORKING)
            first.look()
            first.draft = "see /clear"
            first.hasPasted(listOf("/clear"))
            first.send()
            assertEquals(Fate.Waiting(Why.WORKING), first.fate)
            val room = if (isEnded) room() else first.also { it.takeBack(); it.update(reach(), State.IDLE) }
            room.look()
            assertEquals("see /clear", room.draft)
            room.draft = "/clear"
            room.send()
            assertEquals("$isEnded", "> /clear", her.typed.last())
            her.add("> /clear", Who.ME, room.outgoing!!.id)
            room.look()
            room.save()
        }
    }

    @Test fun whatAnotherAppSharedIsNoCommandLater() = runBlocking {
        val room = room()
        room.look()
        room.add("Note:\n!rm x")
        room.draft = "!rm x"
        room.send()
        assertEquals(listOf("> !rm x"), her.typed)
    }

    @Test fun whileSheWorksTheMessageWaitsAndThenGoesOnce() = runBlocking {
        val room = room(State.WORKING)
        room.draft = "later"
        room.send()
        assertEquals(Fate.Waiting(Why.WORKING), room.fate)
        room.look()
        assertEquals("nothing is even tried while she works", 0, her.asked)
        room.update(reach(), State.IDLE)
        room.look()
        assertEquals(Fate.Sent, room.fate)
        room.look()
        assertEquals(1, her.asked)
    }

    // For the talk that it was written in

    /** Written in a talk with words, while she works. */
    private suspend fun written(words: String = "delete them"): TalkRoom {
        her.add("Shall I delete the old ones?")
        return room(State.WORKING).apply { look(); draft = words; send(); assertEquals(Fate.Waiting(Why.WORKING), fate) }
    }
    private suspend fun TalkRoom.rests() { update(reach(), State.IDLE); repeat(3) { look() } }

    @Test fun aMessageGoesIntoNoTalkThatWasBegunBehindIt() = runBlocking {
        val room = written()
        her.newRecord("r2")
        room.look()
        assertEquals("said at once, and not only when she rests", Fate.Failed(Failure.CLEARED), room.fate)
        room.rests()
        her.add("What next?")
        room.rests()
        assertEquals("nothing is even tried", 0 to emptyList<String>(), her.asked to her.typed)
        room.takeBack()
        assertEquals("delete them" to null, room.draft to room.outgoing)
        room.send()
        assertEquals("the person has seen this one, and says it once more", listOf("delete them"), her.typed)
    }

    @Test fun inTheSameTalkItGoesAsBefore() = runBlocking {
        val room = written()
        her.add("They are of last year.")
        room.rests()
        assertEquals(listOf("delete them") to Fate.Sent, her.typed to room.fate)
    }

    /** The clear comes while the app is not there. The words are a draft then, and no note has to say for which talk they were. */
    @Test fun behindARestartNothingGoesByItself() = runBlocking {
        written()
        her.newRecord("r2")
        val next = room()
        next.rests()
        assertEquals("delete them" to null, next.draft to next.outgoing)
        assertEquals(0, her.asked)
    }

    /** Neither a broken line nor a talk without a name is another talk, and none of them says that it is the same one. */
    @Test fun untilHerTalkIsKnownAgainItWaits() = runBlocking {
        for (trouble in listOf(TalkRead.Lost, TalkRead.NoTalk)) {
            val asked = her.asked
            val room = written()
            her.trouble = trouble
            room.rests()
            assertTrue("$trouble", room.fate is Fate.Waiting)
            assertEquals("$trouble", asked, her.asked)
            her.trouble = null
            room.rests()
            assertEquals("$trouble", Fate.Sent, room.fate)
            // The next room finds nothing of it in the note.
            her.add("delete them", Who.ME, room.newest)
            room.look()
            assertNull("$trouble", room.outgoing)
        }
        val room = written("the last one")
        her.trouble = TalkRead.Lost
        room.rests()
        her.trouble = null
        her.newRecord("r2")
        room.rests()
        assertEquals(Fate.Failed(Failure.CLEARED) to 2, room.fate to her.typed.size)
    }

    /** The words stand there all the same, and the person writes with regard to them. */
    @Test fun whoeverWritesWhileHerTalkHasNoNameWritesForTheLastOne() = runBlocking {
        her.add("Shall I delete the old ones?")
        val room = room()
        room.look()
        her.trouble = TalkRead.NoTalk
        room.look()
        assertEquals("they stand there still", 1, room.reading.items.size)
        room.draft = "delete them"
        room.send()
        room.look()
        assertEquals(Fate.Waiting(Why.UNKNOWN) to 0, room.fate to her.asked)
        her.trouble = null
        her.newRecord("r2")
        her.add("What next?")
        room.look()
        assertEquals(Fate.Failed(Failure.CLEARED) to 0, room.fate to her.asked)
    }

    /** The app is new, and only its note knows which talk the person had before them. */
    @Test fun whoeverWritesBeforeTheFirstLookWritesForTheTalkOfTheNote() = runBlocking {
        her.add("Shall I delete the old ones?")
        room().run { look(); seen(reading.items.last().id); save() }
        her.trouble = TalkRead.Lost
        val room = room()
        room.look()
        room.draft = "delete them"
        room.send()
        assertEquals(Fate.Waiting(Why.UNKNOWN) to 0, room.fate to her.asked)
        her.trouble = null
        her.newRecord("r2")
        her.add("What next?")
        room.look()
        assertEquals(Fate.Failed(Failure.CLEARED) to 0, room.fate to her.asked)
    }

    /** With its first word a talk gets a file on the computer, and another name. */
    @Test fun theFirstWordOfATalkMakesNoOtherOneOfIt() = runBlocking {
        val room = room(State.WORKING)
        room.look()
        room.draft = "and in blue"
        room.send()
        her.newRecord("r2")
        her.add("Good morning.")
        room.look()
        assertEquals(Fate.Waiting(Why.WORKING), room.fate)
        her.newRecord("r3")
        her.add("Something else.")
        room.rests()
        assertEquals("from there on it belongs to that one", Fate.Failed(Failure.CLEARED) to 0, room.fate to her.asked)
    }

    @Test fun whoeverHasNoTalkGetsItWhenSheRests() = runBlocking {
        her.trouble = TalkRead.NoTalk
        val room = room(State.WORKING)
        room.look()
        room.draft = "hello"
        room.send()
        room.rests()
        assertEquals(listOf("hello"), her.typed)
    }

    /** The first try may have been typed, and a second one would be typed into the next talk. */
    @Test fun aDoubtIsNotAskedForInAnotherTalk() = runBlocking {
        her.add("Shall I?")
        val room = room()
        room.look()
        her.next += SayResult.NoAnswer
        room.draft = "yes"
        room.send()
        assertEquals(Fate.Unsure to 1, room.fate to her.asked)
        her.newRecord("r2")
        room.rests()
        assertEquals(Fate.Uncertain to 1, room.fate to her.asked)
        assertEquals(emptyList<String>(), her.typed)
    }

    /** The tap meets what the page shows, also when the look before it has brought another talk. */
    @Test fun nowGoesIntoTheTalkOfTheMessageOrNowhere() = runBlocking {
        val room = written()
        room.update(atWork(), State.WORKING)
        val slow = CompletableDeferred<Unit>()
        her.slow = slow
        val look = launch { room.look() }
        while (!look.isActive) yield()
        yield()
        her.newRecord("r2")
        val tap = launch { room.sendNow() }
        yield()
        her.slow = null
        slow.complete(Unit)
        look.join()
        tap.join()
        assertEquals(Fate.Failed(Failure.CLEARED) to emptyList<String>(), room.fate to her.now)
    }

    // She rests, and an older computer calls it her work

    private var clockMs = 0L
    private suspend fun held(isBackground: Boolean = true): TalkRoom {
        val room = TalkRoom(agent, her, TalkMemory(folder), { 5_000L }, steadyMs = { clockMs }).also { it.update(reach(), State.IDLE, isBackground) }
        her.isAtWork = true
        room.draft = "the red one"
        room.send()
        return room
    }
    private suspend fun TalkRoom.asks(times: Int, everyMs: Long) = repeat(times) { clockMs += everyMs; look() }

    @Test fun aComputerThatWaitsForHerProgramIsNamedAfterAMinute() = runBlocking {
        val room = held()
        room.asks(10, 2_000)
        assertEquals("a newer one says it for some seconds too", Fate.Waiting(Why.WORKING) to false, room.fate to room.isHeldByHerProgram)
        room.asks(19, 2_000)
        assertFalse("58 seconds", room.isHeldByHerProgram)
        room.asks(1, 2_000)
        assertTrue(room.isHeldByHerProgram)
        // It ends, or the computer is updated: the message goes, and the word with it.
        her.isAtWork = false
        room.asks(1, 2_000)
        assertEquals(Triple(Fate.Sent, false, listOf("the red one")), Triple(room.fate, room.isHeldByHerProgram, her.typed))
    }

    @Test fun theWordStaysWhileItIsAskedForOnceMore() = runBlocking {
        val room = held()
        room.asks(2, 30_000)
        assertTrue("three times, and a minute from the first to the last", room.isHeldByHerProgram)
        her.line = CompletableDeferred()
        val look = launch { room.look() }
        while (room.fate != Fate.Sending) yield()
        assertTrue(room.isHeldByHerProgram)
        her.line!!.complete(Unit)
        look.join()
        assertTrue(room.isHeldByHerProgram)
        room.takeBack()
        assertFalse(room.isHeldByHerProgram)
        room.send()
        assertFalse("the next one begins its own minute", room.isHeldByHerProgram)
    }

    /** Whoever leaves the talk and comes back after an hour has not been refused for an hour. */
    @Test fun aPauseBeginsTheMinuteAnew() = runBlocking {
        val room = held()
        room.asks(5, 2_000)
        room.asks(1, 3_600_000)
        assertFalse(room.isHeldByHerProgram)
        room.asks(29, 2_000)
        assertFalse(room.isHeldByHerProgram)
        room.asks(1, 2_000)
        assertTrue(room.isHeldByHerProgram)
    }

    @Test fun anythingElseIsNotHerProgram() = runBlocking {
        val room = held()
        room.asks(29, 2_000)
        her.next += SayResult.NotReady(Why.DRAFT)
        room.asks(2, 2_000)
        assertFalse("somebody was writing there in between", room.isHeldByHerProgram)
        room.asks(29, 2_000)
        room.update(reach(), State.WORKING)
        room.update(reach(), State.IDLE, isBackground = true)
        room.asks(1, 2_000)
        assertFalse("she has worked in between", room.isHeldByHerProgram)
        room.takeBack()
        val other = held(isBackground = false)
        other.asks(40, 2_000)
        assertEquals("no program runs", Fate.Waiting(Why.WORKING) to false, other.fate to other.isHeldByHerProgram)
    }

    /** Her server runs all day. The message does not wait for its end. */
    @Test fun aProgramBehindHerHoldsNoMessageBack() = runBlocking {
        fun her(mode: String?): Pane {
            val reply = JSONObject(File(System.getProperty("kovanz.contract")!!, "agents.json").readText()).getJSONObject("reply").getJSONObject("body")
            reply.getJSONObject("data").getJSONArray("sessions").getJSONObject(0).getJSONArray("panes").getJSONObject(0).put("work_mode", mode)
            return Session.all(Reply.read(200, reply.toString().toByteArray())).single().panes[0]
        }
        val room = room()
        room.look()
        for ((mode, fate) in listOf("waiting" to Fate.Waiting(Why.WORKING), "background" to Fate.Sent)) {
            her(mode).let { room.update(it.reach, it.state) }
            room.draft = mode
            if (room.outgoing == null) room.send() else room.look()
            assertEquals(mode, fate, room.fate)
        }
        assertEquals(listOf("waiting"), this@TalkRoomTest.her.typed)
    }

    @Test fun aQuestionClosesTheFieldAndHoldsAWaitingMessage() = runBlocking {
        val room = room(State.WORKING)
        room.draft = "please wait, do not publish yet"
        room.send()
        for ((reach, state) in listOf(reach(asks = true) to State.IDLE, reach() to State.BLOCKED)) {
            room.update(reach, state)
            assertEquals(Gate.Question, room.gate)
            room.look()
            assertEquals(Fate.Waiting(Why.QUESTION), room.fate)
            room.draft = "more"
            assertFalse(room.canSend)
        }
        assertEquals(0, her.asked)
    }

    @Test fun theComputerCanSayNotNowAndNothingIsLost() = runBlocking {
        val room = room()
        her.next += SayResult.NotReady(Why.DRAFT)
        room.draft = "hello"
        room.send()
        assertEquals(Fate.Waiting(Why.DRAFT), room.fate)
        assertTrue(room.canTakeBack)
        room.look()
        assertEquals(Fate.Sent, room.fate)
        assertEquals(listOf("hello"), her.typed)
    }

    @Test fun aLostAnswerIsAskedForAgainAndNeverTypedTwice() = runBlocking {
        val room = room()
        her.loseAnswers = 3
        room.draft = "once"
        room.send()
        assertEquals(Fate.Unsure, room.fate)
        assertFalse("it may have arrived", room.canTakeBack)
        repeat(3) { room.look() }
        assertEquals(Fate.Sent, room.fate)
        assertEquals(listOf("once"), her.typed)
        assertEquals(4, her.asked)
    }

    /** The computer says these two before it looks the message up: about the first try they say nothing. */
    @Test fun aDoubtStaysADoubtWhenTheComputerRefusesTheSecondTry() = runBlocking {
        for (refusal in listOf(SayResult.Clock, SayResult.TakenOff)) {
            val room = room()
            her.loseAnswers = 1
            room.draft = "once"
            room.send()
            assertEquals(Fate.Unsure, room.fate)
            her.refusals += refusal
            room.look()
            assertEquals("$refusal", Fate.Unsure, room.fate)
            assertFalse("it was typed: a second send would type it twice", room.canTakeBack)
            assertEquals("over a restart as well", Fate.Uncertain, room().fate)
            room.look()
            assertEquals(Fate.Sent, room.fate)
            her.add("once", Who.ME, room.outgoing!!.id)
            room.look()
        }
        assertEquals("once for each of the two rooms", listOf("once", "once"), her.typed)
    }

    @Test fun aFirstTryOfAPhoneThatIsNotKnownWaits() = runBlocking {
        val room = room()
        her.next += SayResult.TakenOff
        room.draft = "hello"
        room.send()
        assertEquals(Fate.Waiting(Why.UNKNOWN), room.fate)
        assertEquals("nothing was typed, so it is a draft after a restart", "hello", room().run { look(); draft })
    }

    @Test fun afterEnoughTriesThePersonLooks() = runBlocking {
        val room = room()
        her.loseAnswers = 1000
        room.draft = "x"
        room.send()
        repeat(TalkRoom.PATIENCE + 5) { room.look() }
        assertEquals(Fate.Uncertain, room.fate)
        assertEquals(TalkRoom.PATIENCE + 1, her.asked)
    }

    @Test fun aRefusalKeepsTheText() = runBlocking {
        val refusals = listOf(SayResult.AgentEnded to Failure.ENDED, SayResult.Changed to Failure.CHANGED, SayResult.BadText to Failure.BAD_TEXT, SayResult.Clock to Failure.CLOCK)
        for ((result, failure) in refusals) {
            val room = room()
            her.next += result
            room.draft = "my text"
            room.send()
            assertEquals(Fate.Failed(failure), room.fate)
            room.look()
            assertEquals("no second try by itself", Fate.Failed(failure), room.fate)
            room.draft = "and more"
            room.takeBack()
            assertEquals("my text\nand more", room.draft)
            assertNull(room.outgoing)
            room.draft = ""
            room.save()
        }
        assertEquals(emptyList<String>(), her.typed)
    }

    /** The person has read that nothing was sent. The next run of the app says nothing else. */
    @Test fun whatWasRefusedAtOnceIsADraftAfterARestart() = runBlocking {
        for (no in listOf(SayResult.AgentEnded, SayResult.Changed, SayResult.BadText, SayResult.NoFile, SayResult.Clock)) {
            val room = room()
            her.next += no
            room.draft = "my text"
            room.send()
            assertTrue("$no", room.fate is Fate.Failed)
            val next = room()
            next.look()
            assertEquals("$no", Triple("my text", null, null), Triple(next.draft, next.fate, next.outgoing))
            next.draft = ""
            next.save()
        }
        assertEquals(emptyList<String>(), her.typed)
    }

    /** Its first try may have been typed, and a no to the second one takes nothing of that back. */
    @Test fun aNoBehindALostAnswerIsStillADoubtAfterARestart() = runBlocking {
        val room = room()
        her.loseAnswers = 1
        room.draft = "once"
        room.send()
        assertEquals(Fate.Unsure, room.fate)
        her.refusals += SayResult.AgentEnded
        room.look()
        assertEquals(Fate.Failed(Failure.ENDED), room.fate)
        assertEquals("" to Fate.Uncertain, room().run { draft to fate })
        assertEquals(listOf("once"), her.typed)
    }

    @Test fun aRoomThatKnowsNothingYetIsClosed() = runBlocking {
        val room = TalkRoom(agent, her, TalkMemory(folder))
        room.draft = "too early"
        assertFalse(room.canSend)
        room.send()
        assertEquals(0, her.asked)
        assertEquals("too early", room.draft)
    }

    @Test fun aMessageThatCannotBeNotedIsNotSent() = runBlocking {
        val room = room()
        room.look()
        folder.deleteRecursively()
        folder.writeText("") // a file stands where the folder should be: nothing can be saved
        room.draft = "typed, and forgotten after a restart"
        room.send()
        assertEquals(Fate.Failed(Failure.NOT_KEPT), room.fate)
        assertTrue(room.isNotSaved)
        room.look()
        assertEquals(0, her.asked)
        assertTrue(folder.delete())
        room.takeBack()
        assertEquals("typed, and forgotten after a restart", room.draft)
        room.send()
        assertEquals(Fate.Sent, room.fate)
        assertEquals(1, her.asked)
        assertFalse(room.isNotSaved)
    }

    @Test fun whenSheIsGoneNothingIsSent() = runBlocking {
        val room = room(State.WORKING)
        room.draft = "too late"
        room.send()
        room.update(null, null)
        assertEquals(Gate.Ended, room.gate)
        room.look()
        assertEquals(Fate.Failed(Failure.ENDED), room.fate)
        room.update(reach(refusal = Why.SPLIT), State.IDLE)
        assertEquals(Gate.ReadOnly(Why.SPLIT), room.gate)
        room.update(reach(agent = null), State.IDLE)
        assertEquals(Gate.ReadOnly(Why.NO_PROCESS), room.gate)
        assertEquals(0, her.asked)
    }

    // What only Android has: a call that did not leave the phone is known as such, and a page can go in the middle of one.

    @Test fun aCallThatNeverLeftThePhoneWaitsLikeANewOne() = runBlocking {
        val room = room()
        her.next += SayResult.NotSent
        room.draft = "in the lift"
        room.send()
        assertEquals(Fate.Waiting(Why.UNKNOWN), room.fate)
        assertTrue("nothing has gone out", room.canTakeBack)
        val afterARestart = room()
        assertEquals("the Inbox names it until her page is there", "in the lift" to "", afterARestart.neverLeft?.text to afterARestart.draft)
        afterARestart.look()
        assertEquals("it comes back as a draft and not as a doubt", "in the lift", afterARestart.draft)
        assertNull(afterARestart.outgoing)
        room.look()
        assertEquals(Fate.Sent, room.fate)
        assertEquals(listOf("in the lift"), her.typed)
    }

    @Test fun aLostAnswerStaysADoubtWhileThePhoneHasNoNetwork() = runBlocking {
        val room = room()
        her.loseAnswers = 1
        room.draft = "once"
        room.send()
        assertEquals(Fate.Unsure, room.fate)
        val way = object : TalkWay by her { override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult = SayResult.NotSent }
        val offline = TalkRoom(agent, way, TalkMemory(folder))
        assertEquals("over a restart as well", Fate.Uncertain, offline.fate)
        her.hold = null
        room.look()
        assertEquals(Fate.Sent, room.fate)
        assertEquals(listOf("once"), her.typed)
    }

    @Test fun noNetworkDoesNotUseUpThePatience() = runBlocking {
        val answers = ArrayDeque(listOf<SayResult>(SayResult.NoAnswer) + List(50) { SayResult.NotSent } + SayResult.Sent)
        val way = object : TalkWay by her { override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>) = answers.removeFirst() }
        val room = TalkRoom(agent, way, TalkMemory(folder)).also { it.update(reach(), State.IDLE) }
        room.draft = "a long tunnel"
        room.send()
        repeat(50) { room.look(); assertEquals(Fate.Unsure, room.fate) }
        room.look()
        assertEquals(Fate.Sent, room.fate)
    }

    @Test fun aPageThatGoesInTheMiddleOfASendLeavesADoubtAndNoLie() = runBlocking {
        val room = room()
        room.look()
        her.hold = CompletableDeferred()
        room.draft = "on its way"
        val page = launch { room.send() }
        while (her.asked == 0) yield()
        yield()
        assertEquals(Fate.Sending, room.fate)
        page.cancelAndJoin()
        assertEquals(Fate.Unsure, room.fate)
        her.hold = null
        room.look() // the page is back
        assertEquals(Fate.Sent, room.fate)
        assertEquals("typed once", listOf("on its way"), her.typed)
    }

    // After a restart

    @Test fun theDraftIsThereAfterARestart() {
        val first = room()
        first.draft = "half a sen"
        first.save()
        assertEquals("half a sen", room().draft)
    }

    @Test fun aMessageThatNeverLeftComesBackAsADraft() = runBlocking {
        val first = room(State.WORKING)
        first.draft = "yesterday"
        first.send()
        val second = room()
        second.look()
        assertEquals("yesterday", second.draft)
        assertNull(second.outgoing)
        assertEquals("it does not go by itself on another day", 0, her.asked)
    }

    @Test fun aMessageWithAnOpenFateIsNotSentAgainAfterARestart() = runBlocking {
        val first = room()
        her.loseAnswers = 1
        first.draft = "once"
        first.send()
        assertEquals(Fate.Unsure, first.fate)
        val second = room()
        assertEquals(Fate.Uncertain, second.fate)
        second.look()
        assertEquals(1, her.asked)
        her.add("once", Who.ME, second.outgoing!!.id)
        second.look()
        assertNull("the talk shows that it arrived", second.outgoing)
        assertNull(room().outgoing)
    }

    @Test fun anotherRunHasItsOwnDraft() {
        val first = room()
        first.draft = "for her"
        first.save()
        assertEquals("", TalkRoom(AgentId("1.2.3", "71.5"), her, TalkMemory(folder)).draft)
    }

    @Test fun aNoteThatCannotBeReadLosesNothing() = runBlocking {
        val first = room()
        first.draft = "first"
        first.save()
        val file = folder.listFiles()!!.single()
        file.setReadable(false)
        assumeFalse("this user may read everything", file.canRead())
        val second = room()
        second.draft = "second"
        second.look()
        file.setReadable(true)
        second.look()
        assertEquals("first\nsecond", second.draft)
        assertEquals("first\nsecond", room().draft)
    }

    /** Nothing goes over a note that cannot be read, and what is typed there stands on the screen alone. */
    @Test fun whatIsTypedOverANoteThatCannotBeReadIsNotSaved() = runBlocking {
        room().apply { draft = "first"; save() }
        val file = folder.listFiles()!!.single()
        assertTrue("a folder is no note, not even for one who may read everything", file.delete() && file.mkdir())
        val second = room()
        second.draft = "second"
        second.look()
        assertEquals("it does not go, and it says why", false to true, second.canSend to second.isNotSaved)
        assertTrue(file.delete())
        second.look()
        assertEquals(true to false, second.canSend to second.isNotSaved)
        assertEquals("second", room().draft)
    }

    /** Loaded when the note could not be read, and saved before the next look: the open message must survive. */
    @Test fun aSaveRightAfterItCanBeReadKeepsTheOldNote() = runBlocking {
        val first = room()
        her.loseAnswers = 1
        first.draft = "on its way"
        first.send()
        val file = folder.listFiles()!!.single()
        file.setReadable(false)
        assumeFalse("this user may read everything", file.canRead())
        val second = room()
        second.draft = "second"
        assertFalse("an older message may stand in the note", second.canSend)
        file.setReadable(true)
        second.save()
        val third = room()
        assertNotNull(third.outgoing)
        assertEquals(first.outgoing?.id, third.outgoing?.id)
        assertEquals(Fate.Uncertain, third.fate)
        assertEquals("second", third.draft)
    }

    // Reading

    @Test fun whatGoesOnIsShownOnlyWhenItIsCertain() = runBlocking {
        val work = Work(0, 0, 1, 0, 0, listOf(Work.Step("Bash", "swift build", null)))
        her.add("one")
        her.doing = work
        val room = room(State.WORKING)
        assertNull("nothing was read yet", room.activity)
        room.look()
        assertEquals(TalkReading.Activity.Doing(work), room.activity)
        her.doing = null
        room.look()
        assertEquals(TalkReading.Activity.Thinking, room.activity)
        her.doing = work
        room.look()
        room.update(reach(), State.IDLE) // stopped in the middle: the record still ends with it
        assertNull(room.activity)
        room.update(reach(asks = true), State.WORKING)
        assertNull("she waits for an answer", room.activity)
        room.update(null, null)
        assertNull(room.activity)
        room.update(reach(), State.WORKING)
        her.trouble = TalkRead.Lost
        room.look()
        assertNull("an old reading is not now", room.activity)
    }

    @Test fun itOpensAtTheFirstThingIHaveNotRead() = runBlocking {
        her.add("one")
        val first = room()
        first.look()
        assertNull("a first visit has no mark", first.reading.firstUnread)
        first.seen("r1-0")
        first.save()
        her.add("mine", Who.ME)
        her.add("two")
        her.add("three")
        val second = room()
        second.look()
        assertEquals("my own words are not news to me", "r1-2", second.reading.firstUnread)
        second.seen("r1-3")
        second.seen("r1-1")
        second.save()
        her.add("four")
        second.look()
        assertEquals("the mark keeps its place while the talk is open", "r1-2", second.reading.firstUnread)
        val third = room()
        third.look()
        assertEquals("scrolling back does not make read things new", "r1-4", third.reading.firstUnread)
    }

    @Test fun twoTalksAreNeverJoined() = runBlocking {
        her.add("old")
        val room = room()
        room.look()
        room.seen("r1-0")
        her.newRecord("r2")
        her.add("new")
        room.look()
        assertEquals(listOf("r2-0"), ids(room))
        assertNull(room.reading.firstUnread)
        her.saysChanged = false // a page of another record, without the word
        her.newRecord("r3")
        her.add("newest")
        room.look()
        assertEquals(listOf("r3-0"), ids(room))
    }

    @Test fun olderItemsComeBeforeWithoutRepeats() = runBlocking {
        her.pageSize = 2
        for (text in listOf("1", "2", "3", "4", "5")) her.add(text)
        val room = room()
        room.look()
        assertEquals(listOf("r1-3", "r1-4"), ids(room))
        assertTrue(room.reading.hasMore)
        room.readOlder()
        room.readOlder()
        assertEquals(listOf("r1-0", "r1-1", "r1-2", "r1-3", "r1-4"), ids(room))
        assertFalse(room.reading.hasMore)
    }

    @Test fun aBrokenLineKeepsWhatWasReadWithItsTime() = runBlocking {
        her.add("one")
        val room = room()
        room.look()
        her.trouble = TalkRead.Lost
        room.look()
        assertEquals(TalkReading.Phase.LOST, room.reading.phase)
        assertEquals(1, room.reading.items.size)
        assertEquals(5_000L, room.reading.readAtMs)
        her.trouble = null
        room.look()
        assertEquals(TalkReading.Phase.READY, room.reading.phase)
        her.trouble = TalkRead.NoTalk
        room.look()
        assertEquals(TalkReading.Phase.NO_TALK, room.reading.phase)
    }

    /** Another one stands in her pane. The computer has answered, so nobody says that it is silent. */
    @Test fun whoeverIsNotThereAnyMoreIsNoSilentComputer() = runBlocking {
        her.add("one")
        her.trouble = TalkRead.Changed
        val room = room()
        room.look()
        assertEquals("at the first look", TalkReading.Phase.NO_TALK, room.reading.phase)
        her.trouble = null
        room.look()
        assertEquals(TalkReading.Phase.READY, room.reading.phase)
        her.trouble = TalkRead.Changed
        room.look()
        assertEquals(TalkReading.Phase.NO_TALK, room.reading.phase)
        assertEquals("what was read stays", 1, room.reading.items.size)
    }

    @Test fun twoLooksNeverRunAtOnceAndASendWaitsForThem() = runBlocking {
        val room = room()
        room.draft = "one"
        val all = listOf(launch { room.look() }, launch { room.look() }, launch { room.send() })
        all.forEach { it.join() }
        room.look()
        assertEquals(listOf("one"), her.typed)
        assertEquals(Fate.Sent, room.fate)
    }

    // The words of the contract

    @Test fun everyAnswerToAMessageHasItsMeaning() {
        fun result(name: String, change: (JSONObject) -> Unit = {}): SayResult {
            val reply = JSONObject(File(System.getProperty("kovanz.contract")!!, "$name.json").readText()).getJSONObject("reply")
            return SayResult.of(Reply.read(reply.getInt("status"), reply.getJSONObject("body").also(change).toString().toByteArray()))
        }
        assertEquals(SayResult.Sent, result("say"))
        assertEquals("the computer stopped between the id and the key", SayResult.Uncertain, result("say") { it.put("result", "unknown") })
        assertEquals(SayResult.AgentEnded, result("agent-ended"))
        assertEquals(SayResult.Changed, result("changed"))
        assertEquals(SayResult.NotReady(Why.WORKING), result("not-ready") { it.put("why", "working") })
        assertEquals("a reason of tomorrow", SayResult.NotReady(Why.UNKNOWN), result("not-ready") { it.put("why", "sleeping") })
        assertEquals(SayResult.NotReady(Why.UNKNOWN), result("refused"))
        assertEquals(SayResult.BadText, result("bad-text"))
        assertEquals(SayResult.Clock, result("clock"))
        assertEquals(SayResult.NoFile, result("no-file"))
        assertEquals(SayResult.TakenOff, result("unauthorized"))
        assertEquals(SayResult.NoAnswer, result("busy"))
        assertEquals(SayResult.NoAnswer, result("kovan-failed"))
        assertEquals("an answer that nobody can read", SayResult.NoAnswer, result("say") { it.remove("result") })
    }
}
