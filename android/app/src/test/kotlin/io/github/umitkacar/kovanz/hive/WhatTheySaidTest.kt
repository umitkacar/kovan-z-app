package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.hive.WhatTheySaid.End
import io.github.umitkacar.kovanz.hive.WhatTheySaid.Told
import io.github.umitkacar.kovanz.hive.WhatTheySaid.Words
import io.github.umitkacar.kovanz.talk.TalkRead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the page "What they said" may know, of whom, and for how long. Names are read with the tables of Android, and Robolectric has them. */
@RunWith(RobolectricTestRunner::class)
class WhatTheySaidTest {
    private var now = 1_000L
    private val said = WhatTheySaid { now }

    private fun agent(n: Int) = AgentId("p$n", "$n.1")
    private fun her(n: Int, at: Long? = n * 100L, state: Pane.State = Pane.State.DONE, attention: Boolean = true, talks: Boolean = true, isCertain: Boolean = true, name: String = "ada$n") =
        Pane("%$n", name, "claude", state, null, attention, Reach(agent(n).takeIf { isCertain }, talks, null, false, null, emptyList(), doneMs = at))
    private fun hive(vararg panes: Pane) = listOf(Session("$0", "work", panes.toList()))
    private val hole = Session("$9", "play", emptyList(), isUnavailable = true)
    private fun item(at: Long, text: String?, who: TalkItem.Who = TalkItem.Who.AGENT, isCut: Boolean = false) = TalkItem("i$at", at, who, text, isCut, null, null)
    private fun talk(vararg items: TalkItem, more: Boolean = false) = TalkRead.Page(TalkPage("s", "c", items.toList(), more, null))
    private fun WhatTheySaid.hears(pairing: String, sessions: List<Session>, seen: SeenEnds = SeenEnds()) = hears(pairing, sessions, seen, now)
    private fun ones(pairing: String) = said.all.single { it.pairing == pairing }.ones
    private fun told() = said.all.associate { it.pairing to it.told }
    private fun saidBy(n: Int, pairing: String = "a") = (ones(pairing).single { it.end.agent == agent(n) }.words as? Words.Said)?.text

    @Test fun whoHasFinishedUnseenStandsThereAndNobodyElse() {
        said.begin(listOf("a"))
        val seen = SeenEnds().with(listOf(her(2)), hive(her(2)))
        said.hears("a", hive(her(1), her(2), her(3, state = Pane.State.WORKING), her(4, state = Pane.State.IDLE), her(5, attention = false), her(6, at = null)), seen)
        assertEquals("the one that was seen is not there, and one without a time is", listOf(agent(1), agent(6)), ones("a").map { it.end.agent })
        assertEquals("work" to "ada1", ones("a").first().run { session to name })
        assertEquals(listOf(End(agent(1), 100), End(agent(6), null)), said.wanted("a"))
    }

    @Test fun eachWordStandsUnderItsOwnComputer() {
        said.begin(listOf("a", "b"))
        for (pairing in listOf("a", "b")) said.hears(pairing, hive(her(1, name = "ada")))
        said.reads("b", End(agent(1), 100), talk(item(50, "from the garden")))
        assertEquals(null to "from the garden", saidBy(1, "a") to saidBy(1, "b"))
        said.reads("a", End(agent(1), 100), talk(item(60, "from the house")))
        assertEquals("from the house" to "from the garden", saidBy(1, "a") to saidBy(1, "b"))
    }

    @Test fun nothingStaysAndNothingComesWhenThePageIsGone() {
        said.begin(listOf("a", "b"))
        said.hears("b", hive(her(1)))
        said.stop()
        assertEquals(emptyList<WhatTheySaid.Of>(), said.all)
        said.reads("b", End(agent(1), 100), talk(item(50, "too late")))
        said.hears("b", hive(her(1)))
        assertEquals("a call that was on its way changes nothing", emptyList<WhatTheySaid.Of>(), said.all)
    }

    @Test fun inThePocketTheOthersAreForgottenAndTheOpenOneStays() {
        said.begin(listOf("a", "b"))
        for (pairing in listOf("a", "b")) { said.hears(pairing, hive(her(1))); said.reads(pairing, End(agent(1), 100), talk(item(50, "words"))) }
        val before = now
        now += 1_000
        said.leavesTheFront(setOf("b"))
        assertEquals("words" to emptyList<WhatTheySaid.One>(), saidBy(1) to ones("b"))
        assertEquals(mapOf("a" to Told.ALL, "b" to Told.NOTHING_YET), told())
        said.hears("b", hive(her(1)), SeenEnds(), before)
        assertEquals("that one was asked for before the pocket", emptyList<WhatTheySaid.One>(), ones("b"))
        said.hears("b", hive(her(1)))
        assertEquals(listOf(End(agent(1), 100)), said.wanted("b"))
    }

    @Test fun onlyWhatWasAskedForSinceItOpenedCounts() {
        val before = now
        now += 1_000
        said.begin(listOf("a", "b", "c"))
        said.hears("a", hive(her(1)), SeenEnds(), before)
        said.isSilent("b", before)
        said.isUnclear("c", before)
        assertEquals(setOf(Told.NOTHING_YET), told().values.toSet())
        assertFalse(said.isAll)
    }

    @Test fun thatWasAllNeedsEveryComputerAndEveryWord() {
        said.begin(listOf("a", "b"))
        said.hears("a", hive(her(1)))
        said.isSilent("b", now)
        said.reads("a", End(agent(1), 100), talk(item(50, "words")))
        assertEquals(mapOf("a" to Told.ALL, "b" to Told.SILENT) to false, told() to said.isAll)
        said.isUnclear("b", now)
        assertEquals(Told.UNCLEAR to false, told()["b"] to said.isAll)
        said.hears("b", hive(her(1, state = Pane.State.WORKING)) + hole)
        assertEquals(Told.A_PART to false, told()["b"] to said.isAll)
        said.hears("b", hive(her(1, isCertain = false)))
        assertEquals("she has finished, and nobody can say who she is", Told.A_PART, told()["b"])
        said.hears("b", hive(her(2)))
        assertEquals("her words are not here yet", Told.ALL to false, told()["b"] to said.isAll)
        said.reads("b", End(agent(2), 200), TalkRead.Lost)
        assertFalse("and could not be read", said.isAll)
        said.shows("b", End(agent(2), 200))
        assertEquals(listOf(End(agent(2), 200)), said.wanted("b"))
        said.reads("b", End(agent(2), 200), talk())
        assertEquals(Words.None to true, ones("b").single().words to said.isAll)
    }

    /** One silent call takes away nothing that was read. */
    @Test fun whoeverIsSilentLaterKeepsWhatItHasTold() {
        said.begin(listOf("a"))
        said.hears("a", hive(her(1)))
        said.reads("a", End(agent(1), 100), talk(item(50, "words")))
        said.isSilent("a", now)
        assertEquals(Told.SILENT to "words", told()["a"] to saidBy(1))
    }

    @Test fun theOrderStandsStillAndANewOneComesBelow() {
        said.begin(listOf("a", "b"))
        said.hears("a", hive(her(1), her(3), her(2, at = null)))
        assertEquals("the latest first, and whoever has no time behind them", listOf(3, 1, 2).map(::agent), ones("a").map { it.end.agent })
        said.hears("a", hive(her(5), her(1), her(2, at = null), her(3)))
        assertEquals(listOf(3, 1, 2, 5).map(::agent), ones("a").map { it.end.agent })
        said.hears("a", hive(her(5)), SeenEnds().with(listOf(her(5)), hive(her(5))))
        assertEquals("no row goes away under the eye, whoever has ended or was seen", 4, ones("a").size)
        assertEquals(listOf("a", "b"), said.all.map { it.pairing })
    }

    @Test fun aWindowInTwoSessionsStandsThereOnce() {
        said.begin(listOf("a"))
        said.hears("a", listOf(Session("$0", "work", listOf(her(1))), Session("$1", "play", listOf(her(1)))))
        assertEquals(1, ones("a").size)
    }

    @Test fun whoeverFinishesOnceMoreHasNewWords() {
        said.begin(listOf("a"))
        said.hears("a", hive(her(1)))
        said.reads("a", End(agent(1), 100), talk(item(50, "the first")))
        said.hears("a", hive(her(1, state = Pane.State.WORKING)))
        assertEquals("she works, and what she said stays", "the first", saidBy(1))
        said.hears("a", hive(her(1, at = 900)))
        assertEquals(true to listOf(End(agent(1), 900)), ones("a").single().isAgain to said.wanted("a"))
        said.reads("a", End(agent(1), 100), talk(item(50, "the first")))
        assertEquals("the call for the old end was on its way", null, saidBy(1))
        said.reads("a", End(agent(1), 900), talk(item(50, "the first"), item(890, "the second")))
        assertEquals("the second", saidBy(1))
    }

    @Test fun whoeverBeginsToAskSaysSoAndIsOnlyANumberElsewhere() {
        said.begin(listOf("a"))
        said.hears("a", hive(her(1), her(2, state = Pane.State.BLOCKED), her(3, state = Pane.State.BLOCKED)))
        assertEquals(listOf(agent(1)) to 2, ones("a").map { it.end.agent } to said.all.single().waiting)
        said.reads("a", End(agent(1), 100), talk(item(50, "words")))
        said.hears("a", hive(her(1, state = Pane.State.BLOCKED), her(2, state = Pane.State.WORKING)))
        assertEquals(true to "words", ones("a").single().needsYou to saidBy(1))
        assertEquals(1, said.all.single().waiting)
    }

    @Test fun twentyAreReadByThemselvesAndTheRestByATap() {
        said.begin(listOf("a"))
        said.hears("a", hive(*(1..22).map { her(it) }.toTypedArray()))
        assertEquals((22 downTo 3).map { End(agent(it), it * 100L) }, said.wanted("a"))
        assertEquals(listOf(Words.Later, Words.Later), ones("a").drop(20).map { it.words })
        assertFalse(said.isAll)
        said.shows("a", End(agent(1), 100))
        assertEquals(End(agent(1), 100), said.wanted("a").last())
    }

    @Test fun whoeverHasNoTalkIsNotAskedFor() {
        said.begin(listOf("a"))
        said.hears("a", hive(her(1, talks = false)))
        assertEquals(Words.NoTalk to emptyList<End>(), ones("a").single().words to said.wanted("a"))
        assertTrue("nothing more can be read of her", said.isAll)
    }

    private fun read() = said.takesRead().flatMap { read -> read.ends.map { (agent, atMs) -> Triple(read.pairing, agent, atMs) } }

    @Test fun seenIsWhatStoodThereToItsEndAndEachEndOnce() {
        said.begin(listOf("a", "b"))
        for (pairing in listOf("a", "b")) said.hears(pairing, hive(her(1), her(2), her(3), her(4), her(5, at = null), her(6, state = Pane.State.WORKING)))
        said.reads("b", End(agent(1), 100), talk(item(50, "words")))
        said.reads("b", End(agent(2), 200), talk(item(50, "half", isCut = true)))
        said.reads("b", End(agent(3), 300), TalkRead.Lost)
        said.reads("b", End(agent(5), null), talk(item(50, "words")))
        for (n in 1..4) said.hasStood("b", End(agent(n), n * 100L))
        said.hasStood("b", End(agent(5), null))
        val taken = said.takesRead().single()
        assertEquals("neither what is cut, nor what was not read, nor what is still asked for, nor an end without a time", "b" to mapOf(agent(1) to 100L), taken.pairing to taken.ends)
        assertEquals("who has finished on that computer", (1..4).map(::agent).toSet(), taken.there)
        said.hasStood("b", End(agent(1), 100))
        assertEquals("the person may have taken it back meanwhile", emptyList<Any>(), read())
        said.hears("b", hive(her(1)) + hole)
        said.reads("b", End(agent(4), 400), talk(item(50, "words")))
        said.hasStood("b", End(agent(4), 400))
        assertEquals("nobody can say who is there", null, said.takesRead().single().there)
    }

    /** The moment and the mark belong to one end, and not to her. */
    @Test fun whoeverFinishesOnceMoreIsNewsOnceMore() {
        said.begin(listOf("a"))
        said.hears("a", hive(her(1)))
        said.reads("a", End(agent(1), 100), talk(item(50, "the first")))
        said.hears("a", hive(her(1, at = 900)))
        said.reads("a", End(agent(1), 900), talk(item(890, "the second")))
        said.hasStood("a", End(agent(1), 100))
        assertEquals("the moment of the old words is none of the new ones", emptyList<Any>(), read())
        said.hasStood("a", End(agent(1), 900))
        assertEquals(listOf(Triple("a", agent(1), 900L)), read())
    }

    @Test fun allSeenTakesNobodyWhoCameWithThePress() {
        said.begin(listOf("a", "b"))
        said.hears("a", hive(her(1), her(2, talks = false), her(3)))
        said.hears("b", hive(her(1)))
        said.reads("a", End(agent(1), 100), talk(item(50, "half", isCut = true)))
        now += WhatTheySaid.MOMENT_MS
        said.reads("b", End(agent(1), 100), talk(item(50, "words")))
        now += 100
        said.allSeen()
        assertEquals("what is cut goes by the press, for it says so", listOf(Triple("a", agent(1), 100L)), read())
        now += WhatTheySaid.MOMENT_MS
        said.allSeen()
        assertEquals(listOf(Triple("b", agent(1), 100L)), read())
    }

    /** They were read before the pocket, and are written when the app leaves the front. */
    @Test fun whatWasReadOutlivesThePocketAndNotThePage() {
        said.begin(listOf("a", "b"))
        said.hears("b", hive(her(1)))
        said.reads("b", End(agent(1), 100), talk(item(50, "words")))
        said.hasStood("b", End(agent(1), 100))
        said.leavesTheFront(setOf("b"))
        assertEquals(listOf(Triple("b", agent(1), 100L)), read())
        said.stop()
        assertEquals(emptyList<Any>(), read())
    }

    @Test fun whoeverComesBackAsksForTheLostOnesAgain() {
        said.begin(listOf("a"))
        said.hears("a", hive(her(1), her(2)))
        said.reads("a", End(agent(1), 100), TalkRead.Lost)
        said.reads("a", End(agent(2), 200), talk(item(50, "words")))
        assertEquals(emptyList<End>(), said.wanted("a"))
        said.asksAgain()
        assertEquals(listOf(End(agent(1), 100)), said.wanted("a"))
    }

    @Test fun oneThatIsNotPairedAnyMoreIsNotOnThePage() {
        said.begin(listOf("a", "b"))
        said.hears("b", hive(her(1)))
        said.are(setOf("a", "c"))
        assertEquals("and nobody comes to the page that stands", listOf("a"), said.all.map { it.pairing })
        said.hears("b", hive(her(1)))
        assertEquals(listOf("a"), said.all.map { it.pairing })
    }

    @Test fun theWordsAreThoseOfTheEnd() {
        val end = End(agent(1), 10_000)
        fun words(vararg items: TalkItem, more: Boolean = false, of: End = end) = Words.of(talk(*items, more = more), of)
        fun text(vararg items: TalkItem) = (words(*items) as? Words.Said)?.text
        val me = TalkItem.Who.ME
        assertEquals("done", text(item(1_000, "first"), item(9_000, "done"), item(9_500, null)))
        assertEquals("several texts of one answer bear the same time", "last", text(item(9_000, "done"), item(9_000, "last")))
        assertEquals("a message has begun another turn", "done", text(item(9_000, "done"), item(12_000, "go on", me), item(13_000, "I go on")))
        assertEquals("so has a program that was running behind her", "done", text(item(9_000, "done"), item(60_000, "the tests are green")))
        assertEquals("her record and her last text are written a moment apart", "done", text(item(9_000, "I look"), item(10_400, "done")))
        assertEquals("but not across a message", "done", text(item(9_000, "done"), item(10_200, "go on", me), item(10_900, "yes")))
        assertEquals("nothing of this end is left in what the computer sends", Words.Lost, words(item(12_000, "go on", me), item(13_000, "yes"), more = true))
        assertEquals(Words.None, words(item(5_000, "hello", me)))
        assertEquals("she has spoken, and nobody can say whether it was for this end", listOf(Words.Lost, Words.Lost), listOf(words(item(12_100, "done")), words(item(5_000, "hello", me), item(12_000, "go on", me), item(13_000, "yes"))))
        assertEquals("without a time it is her last word of now", Words.Said("yes", isCut = false, mayAsk = false), words(item(9_000, "done"), item(12_000, "go on", me), item(13_000, "yes"), of = end.copy(doneMs = null)))
        assertEquals(Words.Said("which one?", isCut = false, mayAsk = true), words(item(9_000, "which one?")))
        assertEquals(Words.Said("a very long", isCut = true, mayAsk = true), words(item(9_000, "a very long", isCut = true)))
        assertEquals(listOf(Words.Lost, Words.NoTalk, Words.Lost), listOf(TalkRead.Lost, TalkRead.NoTalk, TalkRead.Changed).map { Words.of(it, end) })
    }
}
