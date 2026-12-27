package io.github.umitkacar.kovanz.contract

import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.IntroduceResult
import io.github.umitkacar.kovanz.talk.SayResult
import java.io.File
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** tests/contract/v2: the files are the contract. Every one of them is read here with the types of this app. */
@RunWith(RobolectricTestRunner::class)
class ContractTwoTest {
    private val folder = File(System.getProperty("kovanz.contract")!!)
    private val agent = AgentId("4242.1797800000.0.0.0.4250", "4260.1797800100000000")

    private fun vector(name: String) = JSONObject(folder.resolve("$name.json").readText())
    private fun reply(name: String, change: (JSONObject) -> Unit = {}) = vector(name).getJSONObject("reply").let { reply ->
        Reply.read(reply.getInt("status"), reply.getJSONObject("body").also(change).toString().toByteArray())
    }
    private fun JSONArray.texts() = (0 until length()).map(::getString)
    private fun JSONObject.requests() = getJSONArray("requests").let { all -> (0 until all.length()).map(all::getJSONObject) }

    /** Keys in any order, numbers and texts told apart. */
    private fun plain(value: Any?): Any? = when (value) {
        is JSONObject -> value.keys().asSequence().associateWith { plain(value.get(it)) }
        is JSONArray -> (0 until value.length()).map { plain(value.get(it)) }
        else -> value
    }

    private fun assertCall(name: String, call: Call, request: JSONObject = vector(name).getJSONObject("request")) {
        assertEquals("$name: method, path and query", listOf(request.getString("method"), request.getString("path"), request.optString("query")), listOf(call.method, call.path, call.query))
        if (request.has("body")) assertEquals("$name: body", plain(request.getJSONObject("body")), plain(JSONObject(String(call.body))))
        else assertEquals("$name: no body", 0, call.body.size)
    }

    // ---- the signature

    private val signed = vector("signature")
    private val claimed = vector("pair-claim")
    private val curve = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }.getParameterSpec(ECParameterSpec::class.java)
    private fun bytes(base64url: String) = Base64.getUrlDecoder().decode(base64url)

    private fun publicKey(point: ByteArray): PublicKey {
        assertEquals("uncompressed", listOf(65, 4), listOf(point.size, point[0].toInt()))
        val (x, y) = listOf(point.copyOfRange(1, 33), point.copyOfRange(33, 65)).map { BigInteger(1, it) }
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), curve))
    }

    private fun isGood(signature: String, text: String) = Signature.getInstance("SHA256withECDSA").run {
        initVerify(publicKey(bytes(signed.getString("public_key"))))
        update(text.toByteArray())
        verify(bytes(signature))
    }

    /** The key of the example. The file names its private number. */
    private val key = object : PhoneKey {
        override val publicKey = bytes(signed.getString("public_key"))
        override fun sign(text: ByteArray): ByteArray = Signature.getInstance("SHA256withECDSA").run {
            initSign(KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger.valueOf(1797), curve)))
            update(text)
            sign()
        }
    }

    private fun signer(device: String?) = RequestSigner(device, signed.getString("fingerprint"), key, { signed.getLong("now_ms") }, { bytes(signed.getString("nonce")) })

    /** The three requests of the file, made by this app's own calls. */
    private val calls = listOf(
        Call.agents(), Call.terminal(agent), Call.say(agent, "6F1C2D34-5B6A-4C7D-8E9F-0123456789AB", "Testleri çalıştır, sonra özetle."),
    )

    @Test fun everyCallIsSignedOverTheTextOfTheContract() {
        val requests = signed.requests()
        assertEquals(calls.size, requests.size)
        for ((call, request) in calls zip requests) {
            assertCall(call.path, call, JSONObject(request.toString()).apply { if (getString("body").isEmpty()) remove("body") else put("body", JSONObject(getString("body"))) })
            // org.json chooses the order in a body: the text is compared for the very bytes of the file.
            val same = if (call.body.isEmpty()) call else callWith(call, request.getString("body"))
            assertEquals(request.getString("text"), RequestSigner.text(signed.getString("fingerprint"), same, signed.getString("now_ms"), signed.getString("nonce")))
            assertTrue("the signature of the file", isGood(request.getString("signature"), request.getString("text")))

            val headers = signer(signed.getString("device")).headers(same)
            assertEquals(setOf("Kovan-Device", "Kovan-Time", "Kovan-Nonce", "Kovan-Signature"), headers.keys)
            assertEquals(listOf("device", "now_ms", "nonce").map(signed::getString), listOf("Device", "Time", "Nonce").map { headers["Kovan-$it"] })
            assertTrue("our own signature", isGood(headers.getValue("Kovan-Signature"), request.getString("text")))
            assertFalse("over another text", isGood(headers.getValue("Kovan-Signature"), request.getString("text") + "x"))
        }
    }

    private fun callWith(call: Call, body: String) = Call::class.java.declaredConstructors.single { it.parameterCount == 5 }.apply { isAccessible = true }
        .newInstance(call.method, call.path, call.query, body.toByteArray(), call.tap) as Call

    @Test fun theClaimIsSignedWithTheKeyItBringsAndNamesNoPhone() {
        val body = claimed.getJSONObject("request").getJSONObject("body")
        val call = Call.claim(body.getString("code"), body.getString("device_name"), key.publicKey)
        assertCall("pair-claim", call)
        val file = claimed.getJSONObject("signed")
        val same = callWith(call, file.getString("body"))
        assertEquals(file.getString("text"), RequestSigner.text(signed.getString("fingerprint"), same, signed.getString("now_ms"), signed.getString("nonce")))
        assertTrue(isGood(file.getString("signature"), file.getString("text")))
        val headers = signer(device = null).headers(same)
        assertEquals(setOf("Kovan-Time", "Kovan-Nonce", "Kovan-Signature"), headers.keys)
        assertTrue(isGood(headers.getValue("Kovan-Signature"), file.getString("text")))
    }

    /** One key in 128 has a number that begins with a zero. Such a phone could never be paired. */
    @Test fun aSmallNumberKeepsItsZeros() {
        val example = key.publicKey
        fun number(from: Int) = BigInteger(1, example.copyOfRange(from, from + 32))
        assertArrayEquals(example, uncompressed(ECPoint(number(1), number(33))))
        assertArrayEquals(byteArrayOf(4) + ByteArray(31) + 7 + ByteArray(30) + byteArrayOf(-1, 1), uncompressed(ECPoint(BigInteger.valueOf(7), BigInteger.valueOf(0xff01))))
    }

    @Test fun aRandomWordIsNeverUsedTwice() {
        val signer = RequestSigner("0123456789abcdef", signed.getString("fingerprint"), key)
        val words = List(100) { signer.headers(Call.agents()).getValue("Kovan-Nonce") }
        assertEquals(100, words.toSet().size)
        assertTrue(words.all { Regex("[A-Za-z0-9_-]{22}").matches(it) })
        assertThrows(IllegalArgumentException::class.java) { RequestSigner(null, signed.getString("fingerprint").uppercase(), key) }
    }

    /** What the computer named goes back as it came, whatever stands in it: no sign of it can end the query or a line of the signed text. */
    @Test fun aNameInAQueryCannotBecomeAnotherQuery() {
        assertEquals("pin=a%26b%3D%2B%20%0A%C3%A7&process=1", Call.terminal(AgentId("a&b=+ \nç", "1")).query)
    }

    // ---- pairing

    @Test fun pairing() {
        val claim = reply("pair-claim").claim
        assertEquals(Reply.Claim("C".repeat(43), "482913"), claim)
        assertNull("nobody has answered yet", reply("pair-claim").paired)
        assertEquals(Reply.Paired("0123456789abcdef", "my-mac"), reply("pair-paired").paired)
        assertCall("pair-paired", Call.poll("A".repeat(43), claim.secret))
        assertThrows(NotTheContract::class.java) { reply("pair-claim") { it.put("confirm_code", "48291") }.claim }
        for (secret in listOf("", "C".repeat(42), "C".repeat(44), "C".repeat(42) + "=")) assertThrows(secret, NotTheContract::class.java) { reply("pair-claim") { it.put("claim", secret) }.claim }
    }

    /** It goes into a header of every call. */
    @Test fun onlySixteenSignsNameThisPhone() {
        for (id in listOf("", "0123456789abcde", "0123456789abcdef0", "0123456789ABCDEF", "0123456789abcde\n", "0123456789abcdef\n", "0123456789abcde\u0661")) {
            assertThrows(id, NotTheContract::class.java) { reply("pair-paired") { it.put("device_id", id) }.paired }
            assertThrows(id, IllegalArgumentException::class.java) { RequestSigner(id, signed.getString("fingerprint"), key) }
        }
    }

    /** Said no, too late, a wrong code, or another phone was faster. */
    @Test fun aRefusedPairingIsKnown() {
        val no = reply("pair-refused")
        assertEquals(403 to Refusal.Kind.PAIRING_REFUSED, no.status to no.refusal!!.kind)
        assertCall("pair-refused", Call.poll("A".repeat(43), "C".repeat(43)))
        assertThrows(NotTheContract::class.java) { no.paired }
        assertThrows(NotTheContract::class.java) { no.claim }
    }

    // ---- agents

    /** When she had her last word. What is no number is no time. */
    @Test fun whenSheWasDone() {
        fun read(more: String) = Reach(JSONObject("""{"pin":"1","process":"2.3","talk":false$more}""")).doneMs
        assertEquals(1_797_800_362_651, read(""","done_ms":1797800362651"""))
        for (other in listOf("", ""","done_ms":null""", ""","done_ms":"soon"""", ""","done_ms":"100"""")) assertNull(other, read(other))
    }

    @Test fun nothingNewInOneLine() {
        val same = vector("agents").getJSONObject("same")
        val whole = reply("agents")
        val line = Reply.read(200, same.getJSONObject("reply").getJSONObject("body").toString().toByteArray())
        assertCall("agents", Call.agents(whole.state), same.getJSONObject("request"))
        assertEquals(listOf(false, true), listOf(whole, line).map { it.isSame })
        assertEquals("the word that still holds", whole.state!!, line.state)
        assertEquals("made three seconds later", 3_000L, line.capturedMs!! - whole.capturedMs!!)
        fun word(of: Any?) = Reply.read(200, JSONObject().put("version", 2).put("state", of).toString().toByteArray()).state
        for (odd in listOf(null, 7, "", "a".repeat(21), "a".repeat(23), "a".repeat(21) + "&", "a".repeat(22) + "\n")) assertNull("$odd is not sent back", word(odd))
    }

    @Test fun agentsWithTheirReach() {
        assertCall("agents", Call.agents())
        val session = Session.all(reply("agents")).single()
        assertEquals("$0" to "demo", session.id to session.name)
        assertEquals(listOf(Pane.State.WORKING, Pane.State.BLOCKED, Pane.State.UNKNOWN), session.panes.map { it.state })
        assertEquals(listOf("claude", "claude", null), session.panes.map { it.agent })
        assertEquals(listOf(false, true, false), session.panes.map { it.needsAttention })
        assertEquals(listOf("0 work", "0 work", "0 work"), session.panes.map { it.window })
        assertEquals(listOf("", "", ""), session.panes.map { it.task })
        val (works, asks, shell) = session.panes.map { it.reach!! }
        assertEquals(Reach(agent, hasTalk = true, refusal = null, asks = false, question = null, screen = emptyList(), turn = "1797801012345", closes = true, moment = "9f86d081884c7d65", folder = "~/work/garden", project = ProjectWord("TTNCqQHpNMHIhg7HbzFdgg", "main", true), takesNow = true, keeps = true), works)
        assertEquals("nothing to stop", listOf(null, null), listOf(asks.turn, shell.turn))
        assertEquals("a question is answered and not talked over", listOf(false, false), listOf(asks.takesNow, shell.takesNow))
        assertEquals(listOf(false, false), listOf(asks.keeps, shell.keeps))
        assertTrue(works.canType && asks.canType && asks.asks)
        assertEquals(
            Question("5d41402abc4b2a76", "Run this command?", "Run the tests", "swift test", isCut = false, isAltered = false, isAnswerable = true,
                listOf(Question.Choice(1, "Yes", Question.Role.ALLOW), Question.Choice(2, "No", Question.Role.DENY)), tool = "Bash"),
            asks.question,
        )
        assertEquals(4, asks.screen.size)
        assertEquals(Refusal.Why.NO_PROCESS, shell.refusal)
        assertTrue(!shell.canType && shell.agent == null)
    }

    /** Her turn has ended and a program that she started runs on. She rests and takes a text, and `reach` stays as it came. */
    @Test fun aProgramBehindHerIsNoWork() {
        fun her(state: Any, mode: Any?) = Session.all(reply("agents") { body ->
            body.getJSONObject("data").getJSONArray("sessions").getJSONObject(0).getJSONArray("panes").getJSONObject(0).put("state", state).put("work_mode", mode)
        }).single().panes[0].let { it.state to it.isBackground }
        assertEquals(Pane.State.IDLE to true, her("working", "background"))
        for (mode in listOf(null, JSONObject.NULL, "waiting", "", "Background", "of a later KOVAN", true)) assertEquals("$mode", Pane.State.WORKING to false, her("working", mode))
        for (state in Pane.State.entries - Pane.State.WORKING) assertEquals(state to false, her(state.name.lowercase(), "background"))
        assertEquals("a state of tomorrow", Pane.State.UNKNOWN to false, her("dreaming", "background"))
    }

    @Test fun aSessionThatCouldNotBeRead() {
        fun session(change: (JSONObject) -> Unit) = Session.all(reply("agents") { change(it.getJSONObject("data").getJSONArray("sessions").getJSONObject(0)) }).single()
        assertEquals(false to null, session { }.let { it.isUnavailable to it.error })
        assertEquals(true to "no server", session { it.put("unavailable", true).put("error", "no server").put("panes", JSONObject.NULL) }.let { it.isUnavailable to it.error })
        assertEquals("only a plain yes counts", false to null, session { it.put("unavailable", "true").put("error", JSONObject.NULL) }.let { it.isUnavailable to it.error })
        val bare = session { it.getJSONArray("panes").getJSONObject(0).apply { remove("window"); put("task", JSONObject.NULL) } }.panes[0]
        assertEquals(null to null, bare.window to bare.task)
    }

    /** What this app cannot read never opens anything. */
    @Test fun aStrangeReachOpensNothing() {
        fun asking(change: (JSONObject) -> Unit) = Session.all(reply("agents") { body ->
            change(body.getJSONObject("data").getJSONArray("sessions").getJSONObject(0).getJSONArray("panes").getJSONObject(1).getJSONObject("reach"))
        }).single().panes[1].reach
        assertEquals(Refusal.Why.UNKNOWN, asking { it.put("refusal", "a new word") }!!.refusal)
        assertEquals(Refusal.Why.UNKNOWN, asking { it.put("refusal", 7) }!!.refusal)
        assertFalse(asking { it.put("talk", "true") }!!.hasTalk)
        asking { it.getJSONObject("question").remove("hash") }!!.run { assertTrue(asks && question == null) }
        asking { it.getJSONObject("question").remove("command_cut") }!!.run { assertTrue(question!!.isCut) }
        asking { it.getJSONObject("question").put("command_altered", "false") }!!.run { assertTrue(question!!.isAltered) }
        asking { it.getJSONObject("question").put("answerable", 1) }!!.run { assertFalse(question!!.isAnswerable) }
        asking { it.getJSONObject("question").getJSONArray("choices").getJSONObject(0).put("role", "forever") }!!
            .run { assertEquals(Question.Role.OTHER, question!!.choices[0].role) }
        // Folded to 32 bits, 4294967297 would be the first choice.
        for (n in listOf(0L, -1L, 100L, 4294967297L)) asking { it.getJSONObject("question").getJSONArray("choices").getJSONObject(0).put("n", n) }!!.run { assertTrue("$n", asks && question == null) }
        assertEquals(99, asking { it.getJSONObject("question").getJSONArray("choices").getJSONObject(0).put("n", 99) }!!.question!!.choices[0].n)
        assertNull(asking { it.put("turn", 1797801012345) }!!.turn)
        assertNull(asking { it.put("turn", "") }!!.turn)
        assertNull(asking { it.remove("pin") })
    }

    /** The computer finds a word that reads as another one. The warning is never lost on the way to the card, and never a reason to lose the question. */
    @Test fun aQuestionNamesWhatIsNotWhatItSeems() {
        fun asked(change: (JSONObject) -> Unit) = Session.all(reply("agents") { body ->
            change(body.getJSONObject("data").getJSONArray("sessions").getJSONObject(0).getJSONArray("panes").getJSONObject(1).getJSONObject("reach").getJSONObject("question"))
        }).single().panes[1].reach!!.question!!
        assertTrue("nothing to say about this one", asked { }.lookAlikes.isEmpty)
        val named = asked { it.put("look_alikes", vector("agents").getJSONArray("look_alikes")) }
        assertEquals(LookAlikes(listOf(LookAlike("\u0440\u0430ypal", "\u0440\u0430", LookAlike.Script.CYRILLIC, "paypal")), hasUnreadable = false), named.lookAlikes)
        assertEquals("nothing else is another one", asked { }, named.copy(lookAlikes = LookAlikes.NONE))
        for (nothing in listOf(null, JSONObject.NULL, JSONArray())) assertTrue("a computer of before: $nothing", asked { it.put("look_alikes", nothing) }.lookAlikes.isEmpty)
        for (odd in listOf(JSONArray(listOf("paypal")), JSONArray(listOf(JSONObject(mapOf("word" to 1)))), "paypal", 7)) asked { it.put("look_alikes", odd) }.run {
            assertEquals("$odd: it still says that there is something", LookAlikes(emptyList(), hasUnreadable = true), lookAlikes)
            assertEquals(2, choices.size)
        }
    }

    // ---- the talk

    @Test fun aTalk() {
        assertCall("talk", Call.talk(agent))
        assertEquals(vector("talk").getJSONObject("next").getString("query"), Call.talkAfter(agent, "c-3").query)
        assertEquals(vector("talk").getJSONObject("earlier").getString("query"), Call.talkBefore(agent, "i-1").query)
        val page = TalkPage.of(reply("talk"))
        assertEquals(listOf("s-1", "c-3", true), listOf(page.source, page.cursor, page.hasMore))
        assertEquals(listOf(TalkItem.Who.ME, TalkItem.Who.AGENT, TalkItem.Who.AGENT), page.items.map { it.who })
        assertEquals(UUID.fromString("6F1C2D34-5B6A-4C7D-8E9F-0123456789AB"), page.items[0].said)
        assertEquals("Testleri çalıştır, sonra özetle.", page.items[0].text)
        assertEquals(1797800959282, page.items[0].atMs)
        assertEquals(Work(12, 2, 1, 0, 0, listOf(Work.Step("Bash", "swift test", true), Work.Step("Read", "Hive.swift", null))), page.items[1].work)
        assertEquals("110 test geçti, hata yok." to false, page.items[2].text to page.items[2].isCut)
        assertEquals(Work(0, 0, 1, 0, 0, listOf(Work.Step("Bash", "swift build", null))), page.doing)
    }

    @Test fun whatWasRefusedHasNotRun() {
        val work = Work(vector("talk").getJSONObject("refused").getJSONObject("work"))
        assertEquals("the computer counts it as failed for an older phone", Work(0, 0, 0, 0, 0, listOf(Work.Step("Bash", "Remove the old build", false, isRefused = true)), refused = 1), work)
    }

    @Test fun anOlderComputerSaysOnlyFailed() {
        fun work(text: String) = Work(JSONObject(text))
        assertEquals(Work(0, 0, 2, 0, 1, listOf(Work.Step("Bash", "swift test", false))), work("""{"ran":2,"failed":1,"steps":[{"tool":"Bash","title":"swift test","ok":false}]}"""))
        assertEquals(Work(0, 0, 3, 0, 2, emptyList(), refused = 1), work("""{"ran":3,"failed":3,"refused":1}"""))
        assertEquals("never less than none", Work(0, 0, 0, 0, 0, emptyList(), refused = 2), work("""{"failed":1,"refused":2}"""))
    }

    // ---- a message and an answer

    @Test fun aMessageAndAnAnswer() {
        assertCall("say", calls[2])
        assertCall("answer", Call.answer(AgentId("4242.1797800000.0.1.1.4251", "4271.1797800200000000"), "7A2B3C4D-5E6F-4071-8293-A4B5C6D7E8F9", "5d41402abc4b2a76", 2, Tap(0)))
        for (name in listOf("say", "answer")) {
            assertEquals(listOf(true, false), vector(name).getJSONArray("result").texts().map { result -> reply(name) { it.put("result", result) }.isSent })
            assertThrows("no result is no yes and no no", NotTheContract::class.java) { reply(name) { it.remove("result") }.isSent }
        }
    }

    @Test fun aStop() {
        assertCall("stop", Call.stop(agent, "2C3D4E5F-6071-4823-94A5-B6C7D8E9F0A1", "1797801012345"))
        assertEquals(listOf(true, false), vector("stop").getJSONArray("result").texts().map { result -> reply("stop") { it.put("result", result) }.isStopped })
        assertThrows(NotTheContract::class.java) { reply("stop") { it.remove("result") }.isStopped }
        assertFalse("a stop is no message", reply("stop").isSent)
        assertFalse("and a message is no stop", reply("say").isStopped)
    }

    @Test fun aNewAgent() {
        assertCall("agent-new", Call.begin("3C1D2E4F-5A6B-4C7D-8E9F-0123456789AB", "3f2a9c1e5b7d4860", Tap(0)))
        assertEquals(Task.Agent("kovan-garden", AgentId("4242.1797800000.7.7.9.4301", "4301.1797801050000000")), Task.Agent.begun(reply("agent-new")))
        assertNull("she runs, and nobody can name her yet", Task.Agent.begun(reply("agent-new") { it.put("agent", JSONObject.NULL) }))
        for (odd in listOf("name", "pin", "process")) assertThrows(odd, NotTheContract::class.java) { Task.Agent.begun(reply("agent-new") { it.getJSONObject("agent").remove(odd) }) }
        assertThrows(NotTheContract::class.java) { Task.Agent.begun(reply("agent-new") { it.put("agent", "her") }) }
    }

    @Test fun herEnd() {
        val her = AgentId("4242.1797800000.7.7.9.4301", "4301.1797801050000000")
        assertCall("agent-close", Call.close(her, "3C1D2E4F-5A6B-4C7D-8E9F-0123456789AB", "9f86d081884c7d65", Tap(0)))
        assertEquals(listOf(true, false), vector("agent-close").getJSONArray("result").texts().map { result -> reply("agent-close") { it.put("result", result) }.isClosed })
        assertThrows(NotTheContract::class.java) { reply("agent-close") { it.remove("result") }.isClosed }
    }

    /** What stands beside her about an end: only the plain word says yes, and what cannot be read offers nothing. */
    @Test fun whetherSheCanBeEnded() {
        fun works(change: (JSONObject) -> Unit) = Session.all(reply("agents") { change(it.getJSONObject("data").getJSONArray("sessions").getJSONObject(0).getJSONArray("panes").getJSONObject(0).getJSONObject("reach")) }).single().panes[0].reach!!
        assertEquals(true to false, works {}.run { closes to runsBehind })
        assertTrue(works { it.put("background", true) }.runsBehind)
        for ((value, takes) in listOf(true to true, false to false, 1 to false, "true" to false, JSONObject.NULL to false, null to false)) assertEquals("now is $value", takes, works { it.put("now", value) }.takesNow)
        for (odd in listOf("true", 1, JSONObject.NULL)) assertFalse("$odd", works { it.put("closes", odd) }.closes)
        for (odd in listOf("", 7, JSONObject.NULL)) assertNull("$odd", works { it.put("moment", odd) }.moment)
        assertNull(works { it.remove("folder") }.folder)
    }

    /** Three words, written as the computer writes them. Any other, and an older computer that has none, says nothing. */
    @Test fun whyNothingGoesIntoTheMiddleOfHerWork() {
        fun why(change: (JSONObject) -> Unit) = Session.all(reply("agents") { change(it.getJSONObject("data").getJSONArray("sessions").getJSONObject(0).getJSONArray("panes").getJSONObject(0).getJSONObject("reach")) }).single().panes[0].reach!!.notNow
        assertNull("she takes a message", why {})
        for ((word, meant) in listOf("untried" to Reach.NotNow.UNTRIED, "fails" to Reach.NotNow.FAILS, "own_keys" to Reach.NotNow.OWN_KEYS)) assertEquals(word, meant, why { it.put("now", false).put("now_why", word) })
        for (odd in listOf(JSONObject.NULL, null, "", "a_word_of_tomorrow", "UNTRIED", "own keys", 1, true)) assertNull("$odd", why { it.put("now", false).put("now_why", odd) })
    }

    /** A word that is none says nothing, and she herself is shown as always. */
    @Test fun inWhichProjectSheWorks() {
        fun project(change: (JSONObject) -> Unit) = Session.all(reply("agents") { change(it.getJSONObject("data").getJSONArray("sessions").getJSONObject(0).getJSONArray("panes").getJSONObject(0).getJSONObject("reach")) }).single().panes[0].reach!!.project
        fun word(text: String) = project { it.put("project", JSONObject(text)) }
        val same = "TTNCqQHpNMHIhg7HbzFdgg"
        assertEquals(ProjectWord(same, "main", true), project {})
        assertEquals(ProjectWord(same, null, null), word("""{"same":"$same","branch":null,"open":null}"""))
        assertEquals("only the plain words say it", ProjectWord(same, null, null), word("""{"same":"$same","branch":7,"open":"true"}"""))
        assertEquals(ProjectWord(same, "a b", false), word("""{"same":"$same","branch":"a\u202Eb","open":false}"""))
        assertNull("nothing that could be seen", word("""{"same":"$same","branch":"\u200B"}""")!!.branch)
        for (none in listOf("short", "${same}g", same.dropLast(1) + "!", same.dropLast(1) + "ş", same.dropLast(1) + "\\n")) assertNull(none, word("""{"same":"$none"}"""))
        for (none in listOf(JSONObject(), JSONObject.NULL, 5, same)) assertNull("$none", project { it.put("project", none) })
        assertNull("an older computer", project { it.remove("project") })
    }

    @Test fun theCheckOfTheConnection() {
        assertCall("check", Call.check(), JSONObject("""{"method":"GET","path":"/v2/check"}"""))
        val all = ComputerCheck.Subject.entries
        assertEquals(all.map { ComputerCheck(it, ComputerCheck.State.OK) } to "kovan 0.9.0-alpha.5", reply("check").let { ComputerCheck.all(it) to ComputerCheck.kovan(it) })
        val strange = reply("check") { it.getJSONObject("data").put("checks", JSONArray("""[{"id":"kovan","state":"splendid"},{"id":"moon","state":"ok"},{"id":"claude"}]""")).put("kovan_version", "a\u202Eb\nc") }
        assertEquals("what was left out is not known either", all.map { ComputerCheck(it, ComputerCheck.State.UNKNOWN) }, ComputerCheck.all(strange))
        assertEquals("a b c", ComputerCheck.kovan(strange))
        val whole = "kovan 0.9.0-alpha.5 (${"0".repeat(40)}, build 2026.12.23-2)"
        assertEquals("the last sign counts for whoever helps", whole, ComputerCheck.kovan(reply("check") { it.getJSONObject("data").put("kovan_version", whole) }))
        assertNull(ComputerCheck.kovan(reply("check") { it.getJSONObject("data").put("kovan_version", JSONObject.NULL) }))
        assertThrows(NotTheContract::class.java) { ComputerCheck.all(reply("check") { it.getJSONObject("data").remove("checks") }) }
    }

    // ---- projects and tasks

    @Test fun aSecondComputerIsIntroduced() {
        assertCall("machines", Call.machines())
        assertCall("introduce", Call.introduce("6D708192-A3B4-4C5D-8E9F-0A1B2C3D4E5F", "studio"))
        val offer = (IntroduceResult.of(reply("introduce")) as IntroduceResult.Introduced).offer
        assertEquals(listOf(Address("100.64.0.9", 8765), "ab".repeat(32), "A".repeat(43), "studio-mac"), listOf(offer.address, offer.fingerprint, offer.code, offer.name))
        for (why in vector("not-introduced").getJSONArray("why").texts()) assertEquals(IntroduceResult.Not(Refusal.Why.valueOf(why.uppercase())), IntroduceResult.of(reply("not-introduced") { it.put("why", why) }))
        assertEquals("every reason has its own words", IntroduceResult.REASONS.map { it.name.lowercase() }.toSet(), vector("not-introduced").getJSONArray("why").texts().toSet())
    }

    @Test fun projects() {
        assertCall("projects", Call.projects())
        assertEquals(
            listOf(Project("3f2a9c1e5b7d4860", "garden", "~/work/garden", 1, 1797800989282, true), Project("8c0d17aa42e96b35", "letters", "~/Documents/letters", 0, 1797714649282, false)),
            Project.all(reply("projects")),
        )
        fun first(change: (JSONObject) -> Unit) = Project.all(reply("projects") { change(it.getJSONObject("data").getJSONArray("projects").getJSONObject(0)) })[0]
        assertNull("nobody can tell", first { it.put("asks", JSONObject.NULL) }.asks)
        assertNull("a word is no yes", first { it.put("asks", "true") }.asks)
    }

    @Test fun tasksWithTheirState() {
        val file = vector("tasks")
        assertCall("tasks", Call.tasks())
        assertEquals(file.getJSONObject("project").getString("query"), Call.tasks("3f2a9c1e5b7d4860").query)
        val tasks = Task.all(reply("tasks"))
        assertEquals(file.getJSONArray("state").texts().map { it.uppercase() }, tasks.map { it.state.name })
        assertEquals(listOf(Task.Why.BUSY, null, null, null, Task.Why.ENDED), tasks.map { it.why })
        assertEquals(listOf(true, false, false, false, false), tasks.map { it.canBeDropped })
        assertEquals(listOf(false, false, false, true, true), tasks.map { it.canBeForgotten })
        assertEquals(listOf(null, null, null, "All 110 tests pass.", null), tasks.map { it.result })
        assertEquals(listOf(Task.Agent("ada", agent), null), listOf(tasks[0].agent, tasks[4].agent))
        assertEquals(1797800749282 to 1797801044282, tasks[0].madeMs to tasks[0].sinceMs)
        // The computer writes no_file as well; the list of the contract is about to name it.
        val whys = file.getJSONObject("why").let { it.getJSONArray("waiting").texts() + it.getJSONArray("unknown").texts() + "no_file" }.distinct()
        assertEquals("every reason of the contract, and one of tomorrow", whys.map { it.uppercase() } + "OTHER", Task.Why.entries.sortedBy { whys.indexOf(it.name.lowercase()).let { at -> if (at < 0) 99 else at } }.map { it.name })
        for (why in whys) assertEquals(why.uppercase(), task { it.put("why", why) }.why!!.name)
        assertEquals("whether she got it", listOf(false, true, true, true, true), tasks.map { it.isTyped })
        for (nothing in listOf(null, JSONObject.NULL, "false", 0)) assertNull("$nothing is no word of it", task { it.put("typed", nothing) }.isTyped)
        assertEquals("whether this phone gave it", listOf(true, false, true, true, true), tasks.map { it.isMine })
        for (nothing in listOf(null, JSONObject.NULL, "true", 1)) assertNull("$nothing is no word of it", task { it.put("mine", nothing) }.isMine)
        assertEquals("most tasks have no file", emptyList<TalkFile>(), tasks.flatMap { it.files })
    }

    private fun task(change: (JSONObject) -> Unit) = Task.all(reply("tasks") { change(it.getJSONObject("data").getJSONArray("tasks").getJSONObject(0)) })[0]

    @Test fun aTaskOfTomorrowIsNeverTakenForDone() {
        for (why in listOf(JSONObject.NULL, "busy", "ended", "new")) for (state in listOf("resting", "", 7)) {
            val strange = task { it.put("state", state).put("why", why) }
            assertEquals("$state $why", listOf(Task.State.OTHER, false, false), listOf(strange.state, strange.canBeDropped, strange.canBeForgotten))
        }
        assertEquals(Task.Why.OTHER, task { it.put("why", "new") }.why)
        assertNull("she cannot be reached without her process", task { it.getJSONObject("agent").put("process", JSONObject.NULL) }.agent!!.id)
        assertTrue(task { it.put("result", "x").put("result_cut", true) }.isResultCut)
    }

    /** testAStateOfTomorrowIsNeverDeleted of the iPhone. */
    @Test fun aStateOfTomorrowIsNeverDeleted() {
        for ((state, isFree) in listOf("resting" to false, "working" to false, "done" to true, "unknown" to true)) {
            val task = task { it.put("state", state) }
            assertEquals(state, isFree to false, task.canBeForgotten to task.canBeDropped)
        }
    }

    @Test fun aNewTaskAndItsEnd() {
        val new = vector("task-new")
        val asked = new.getJSONObject("request").getJSONObject("body")
        val (id, project, text) = listOf("id", "project", "text").map(asked::getString)
        assertCall("task-new", Call.give(id, project, text, tap = Tap(5)))
        assertEquals("only a task that names nobody can start an agent", listOf(Tap(5), null), listOf(Call.give(id, project, text, tap = Tap(5)), Call.give(id, project, text, agent, tap = Tap(5))).map { it.tap })
        assertEquals(plain(new.getJSONObject("to_one").getJSONObject("agent")), plain(JSONObject(String(Call.give(id, project, text, agent, tap = null).body)).getJSONObject("agent")))
        val given = Task.given(reply("task-new"))
        assertEquals(listOf(id, project, text, Task.State.WAITING, Task.Why.STARTING, null), listOf(given.id, given.project, given.text, given.state, given.why, given.agent))

        assertCall("task-drop", Call.drop(id))
        assertTrue(reply("task-drop").isRemoved)
        val file = vector("task-drop")
        val forget = file.getJSONObject("forget")
        assertEquals("POST" to forget.getString("path"), Call.forget(id).let { it.method to it.path })
        assertEquals(id, JSONObject(String(Call.forget(id).body)).getString("id"))
        fun read(part: JSONObject) = Reply.read(part.getInt("status"), part.getJSONObject("body").toString().toByteArray())
        assertTrue(read(forget.getJSONObject("reply")).isRemoved)
        assertEquals(Refusal.Kind.BEGUN to Refusal.Kind.OPEN, read(file.getJSONObject("refused")).refusal!!.kind to read(forget.getJSONObject("refused")).refusal!!.kind)
    }

    @Test fun filesGoWithATaskAndStandInIt() {
        val asked = vector("task-files").getJSONObject("request").getJSONObject("body")
        val (id, project, text) = listOf("id", "project", "text").map(asked::getString)
        assertCall("task-files", Call.give(id, project, text, files = asked.getJSONArray("files").texts(), tap = Tap(5)))
        assertFalse("a task without files says nothing of them", JSONObject(String(Call.give(id, project, text, tap = null).body)).has("files"))
        assertEquals(listOf(TalkFile("page.jpg", FileKind.JPEG), TalkFile("notes.txt", FileKind.TEXT)), Task.given(reply("task-files")).files)
        fun files(value: Any?) = Task.given(reply("task-files") { it.getJSONObject("task").put("files", value) }).run { assertEquals(text, this.text); files }
        for (strange in listOf(null, 7, JSONObject())) assertEquals("$strange", emptyList<TalkFile>(), files(strange))
        assertEquals("one that cannot be read hides neither the task nor the other", listOf(TalkFile("a", FileKind.GONE)), files(JSONArray("""[7,{"name":"x"},{"name":"a","kind":"gone"}]""")))
    }

    // ---- files

    @Test fun aFileIsSignedByItsOwnBytes() {
        val file = vector("file")
        val bytes = byteArrayOf(-1, -40, -1, 0, 10)
        val call = Call.file("0B2E9C54-6D1A-4F0E-9A57-3C1D2E4F5A6B", "Garden.jpg", bytes)
        val request = file.getJSONObject("request")
        assertEquals(listOf("method", "path", "query").map(request::getString), listOf(call.method, call.path, call.query))
        assertArrayEquals("the body is the file itself", bytes, call.body)

        val headers = signer(signed.getString("device")).headers(call)
        assertEquals(request.getJSONObject("headers").keys().asSequence().toSet() - "Content-Length", headers.keys - setOf("Kovan-Device", "Kovan-Time", "Kovan-Nonce", "Kovan-Signature"))
        assertEquals(DIGEST, headers["Kovan-Body"])
        val text = RequestSigner.text(signed.getString("fingerprint"), call, signed.getString("now_ms"), signed.getString("nonce"))
        assertEquals("the same one stands in the signed text", DIGEST, text.lines().last())
        assertTrue(isGood(headers.getValue("Kovan-Signature"), text))
        for (other in listOf(Call.fileLimits(), Call.forgetFile("x"), Call.say(agent, "x", "y"))) assertFalse(other.path, "Kovan-Body" in signer(signed.getString("device")).headers(other))
        assertEquals("id=x&name=a%20%26%20b%2F%C3%A7.jpg", Call.file("x", "a & b/ç.jpg", bytes).query)

        val id = UUID.fromString("0b2e9c54-6d1a-4f0e-9a57-3c1d2e4f5a6b")
        assertEquals(SentFile(id, "Garden.jpg", FileKind.JPEG, 482913), SentFile.of(reply("file")))
        assertEquals(FileKind.OTHER, SentFile.of(reply("file") { it.getJSONObject("file").put("kind", "a_new_word") }).kind)
        assertThrows(NotTheContract::class.java) { SentFile.of(reply("file") { it.getJSONObject("file").put("id", "1") }) }
        assertEquals(listOf("bad_file", "place"), reply("bad-file").refusal!!.run { listOf(kind.name.lowercase(), why!!.name.lowercase()) })
        for (why in listOf("kind", "broken")) assertEquals(why.uppercase(), reply("bad-file") { it.put("why", why) }.refusal!!.why!!.name)
    }

    @Test fun aComputerSaysWhichFilesItTakes() {
        assertCall("file-limits", Call.fileLimits())
        assertEquals(FileLimits(mapOf(FileKind.JPEG to 10_000_000L, FileKind.PDF to 10_000_000L, FileKind.PNG to 10_000_000L, FileKind.TEXT to 250_000L), 4, withTasks = true), FileLimits.of(reply("file-limits")))
        val tomorrow = FileLimits.of(reply("file-limits") { it.getJSONObject("limits").put("a_new_kind", 5).put("gone", 5).remove("pdf") })
        assertEquals("a kind that this app cannot send is no kind to choose", setOf(FileKind.JPEG, FileKind.PNG, FileKind.TEXT), tomorrow.largest.keys)
        // It would start a task without its files and not say so.
        for (word in listOf(null, false, "true", 1)) assertFalse("$word", FileLimits.of(reply("file-limits") { it.put("with_tasks", word) }).withTasks)
        assertThrows(NotTheContract::class.java) { FileLimits.of(reply("file-limits") { it.getJSONObject("limits").put("jpeg", "much") }) }
        assertEquals("an older one", Refusal.Kind.NOT_FOUND, reply("not-found").refusal!!.kind)
    }

    /** One for somebody who works: the computer takes it, says what became of it, and gives it back. */
    @Test fun aMessageThatWaitsAtTheComputer() {
        val file = vector("kept")
        val id = "6F1C2D34-5B6A-4C7D-8E9F-0123456789AB"
        fun read(answer: JSONObject) = Reply.read(answer.getInt("status"), answer.getJSONObject("body").toString().toByteArray())
        assertCall("kept", Call.say(agent, id, "Testleri çalıştır, sonra özetle.", keep = Keep("[Saat 14:38, son sözlerinizden önce yazıldı]", 1_797_801_040_000, talk = "s-1")))
        assertFalse("an older computer hears what it has always heard", JSONObject(String(Call.say(agent, id, "x").body)).has("keep"))
        fun keep(always: Boolean) = JSONObject(String(Call.say(agent, id, "x", keep = Keep("[x]", 5, always)).body)).getJSONObject("keep")
        assertEquals("only who wants it says it", true to false, keep(true).getBoolean("always") to keep(false).has("always"))
        assertFalse("without a page of her talk there is no name of one", keep(false).has("talk"))
        fun written(oldMs: Long?) = JSONObject(String(Call.say(agent, id, "x", keep = Keep("[x]", 5, oldMs = oldMs)).body)).getJSONObject("keep")
        assertEquals("how long ago it was written, if anybody can say it", listOf(0L, 5_400_000L, null), listOf(0L, 5_400_000L, null).map { old -> written(old).run { if (has("old_ms")) getLong("old_ms") else null } })
        val waits = Kept.Waits(Refusal.Why.WORKING, 1_797_808_249_282)
        assertEquals(SayResult.Taken(waits), SayResult.of(reply("kept")))
        assertEquals(SayResult.Taken(Kept.Back(Kept.Why.ENDED)), SayResult.of(read(file.getJSONObject("back"))))
        assertEquals("every reason of the contract has its word", file.getJSONArray("whys").texts(), Kept.Why.entries.map { it.name.lowercase() })
        assertEquals("a new one is no promise that nothing was typed", SayResult.Taken(Kept.Back(Kept.Why.UNCERTAIN)), SayResult.of(Reply.read(200, """{"version":2,"result":"back","why":"tired"}""".toByteArray())))
        assertEquals("the computer could not look: a doubt, and never a no", SayResult.NoAnswer, SayResult.of(Reply.read(502, """{"version":2,"error":"kovan_failed"}""".toByteArray())))
        assertEquals("without its end nobody can say how long", SayResult.NoAnswer, SayResult.of(reply("kept") { it.remove("until_ms") }))
        assertEquals(listOf(SayResult.Sent, SayResult.Uncertain, SayResult.NoAnswer), listOf("sent", "unknown", 7).map { word -> SayResult.of(reply("kept") { it.put("result", word) }) })

        val list = file.getJSONObject("list")
        assertCall("kept, the list", Call.kept(), list.getJSONObject("request"))
        val rows = Kept.all(read(list.getJSONObject("reply")))
        assertEquals("what was typed is named too", listOf(Kept.Row(UUID.fromString("5E0B1C23-4A59-4B6C-8D7E-FF0123456789"), agent, Kept.Sent, "garden"), Kept.Row(UUID.fromString(id), agent, waits, "garden"), Kept.Row(UUID.fromString("7A2D3E45-6C7B-4D8E-9FA0-123456789ABC"), AgentId("4242.1797800000.0.1.1.4251", "4271.1797800200000000"), Kept.Back(Kept.Why.CLEARED), "recipes")), rows)
        fun changed(name: String, value: Any) = Kept.all(read(JSONObject(list.getJSONObject("reply").toString()).also { it.getJSONObject("body").getJSONArray("kept").getJSONObject(2).put(name, value) }))
        assertEquals(listOf(Kept.Sent, Kept.Back(Kept.Why.UNCERTAIN)), listOf("sent", "new word").map { changed("result", it).last().kept })
        assertEquals("nothing is a name that nobody can see", listOf("a b", null, null), listOf<Any>("a\u202Eb", " ", 7).map { changed("name", it).last().name })
        for ((name, odd) in listOf("id" to "x", "result" to 7, "pin" to 7)) assertThrows("nobody would know what became of one that is left out: $name", NotTheContract::class.java) { changed(name, odd) }

        val drop = file.getJSONObject("drop")
        assertCall("kept, back", Call.dropSaid(id), drop.getJSONObject("request"))
        assertEquals("she may have read the second one", true to false, read(drop.getJSONObject("reply")).isRemoved to read(drop.getJSONObject("unknown")).isRemoved)
        assertEquals(Refusal.Kind.BEGUN, read(drop.getJSONObject("refused")).refusal!!.kind)

        fun item(more: String) = TalkItem(JSONObject("""{"id":"a","at_ms":9,"who":"me","text":"x"$more}""")).writtenMs
        assertEquals(listOf(7L, null, null), listOf(item(""","written_ms":7"""), item(""), item(""","written_ms":"7"""")))
    }

    @Test fun filesGoWithAMessageAndStandInTheTalk() {
        assertCall("say-files", Call.say(agent, "A4C81F02-3E5D-4B79-8C60-1D2E3F405162", "Bu çiçek ne?", listOf("0B2E9C54-6D1A-4F0E-9A57-3C1D2E4F5A6B", "7D2E4A10-93BC-4F58-B1C6-5E0F9A8B7C6D")))
        assertEquals(listOf(true, false), vector("say-files").getJSONArray("result").texts().map { result -> reply("say-files") { it.put("result", result) }.isSent })
        val now = JSONObject(String(Call.say(agent, "i", "look", now = Tap(0)).body))
        assertEquals("an older computer hears what it has always heard", true to false, now.remove("now") to JSONObject(String(Call.say(agent, "i", "look").body)).has("now"))
        assertEquals("and nothing else is new", JSONObject(String(Call.say(agent, "i", "look").body)).toString(), now.toString())
        assertFalse("none is none, for an older computer too", JSONObject(String(Call.say(agent, "i", "look").body)).has("files"))
        val call = Call.forgetFile("x")
        assertEquals(listOf("POST", "/v2/file/forget", """{"id":"x"}"""), listOf(call.method, call.path, String(call.body)))
        assertCall("talk-files", Call.talk(agent))
        val said = TalkPage.of(reply("talk-files")).items.single()
        assertEquals(listOf(TalkFile("Garden.jpg", FileKind.JPEG), TalkFile("", FileKind.GONE)), said.files)
        assertEquals("Bu çiçek ne?" to UUID.fromString("A4C81F02-3E5D-4B79-8C60-1D2E3F405162"), said.text to said.said)
        assertEquals("a talk without files", List(3) { emptyList<TalkFile>() }, TalkPage.of(reply("talk")).items.map { it.files })
    }

    @Test fun theLinesOfATerminal() {
        assertCall("lines", Call.lines(agent))
        assertEquals(Lines(listOf("$ swift test", "", "Test Suite 'All tests' passed.", "Günaydın 🐝"), true, false, 1797801049282), Lines.of(reply("lines")))
        fun changed(name: String, value: Any?) = reply("lines") { it.getJSONObject("data").put(name, value) }
        assertEquals("the other way round", false to true, Lines.of(reply("lines") { it.getJSONObject("data").put("more", false).put("alternate", true) }).run { hasMore to isScreenOnly })
        assertEquals("an empty terminal", emptyList<String>(), Lines.of(changed("lines", JSONArray())).lines)
        // A search must not say "not there" about a line that this app could not read, nor keep silent about older ones.
        for ((name, value) in listOf("lines" to null, "lines" to "a", "lines" to JSONArray("""["a",7]"""), "lines" to JSONArray("""["a",null]"""), "more" to null, "more" to "true", "more" to 1, "alternate" to null, "alternate" to "false"))
            assertThrows("$name $value", NotTheContract::class.java) { Lines.of(changed(name, value)) }
        assertThrows(NotTheContract::class.java) { Lines.of(reply("lines") { it.remove("captured_ms") }) }
    }

    @Test fun whatHappened() {
        assertCall("happened", Call.happened("5b0c9e2f7a1d4c38-1c2"))
        assertEquals("without a place: the last day", "/v2/happened", Call.happened().target)
        fun told(part: String) = Happened.of(reply("happened") { it.put("data", vector("happened").getJSONObject(part).getJSONObject("data")) })
        val rows = listOf(
            Happened.Row("claude %0", agent, 3, 1797800929282, 1, 1797800749282, null, null),
            Happened.Row("claude %2", AgentId("4242.1797800000.0.0.2.4350", "4360.1797800100000000"), 1, 1797793600000, 0, null, 1797790000000, 1797797200000),
        )
        assertEquals(Happened(rows, "5b0c9e2f7a1d4c38-1f4", 1797772200000, true, false, 1797801049282), Happened.of(reply("happened")))
        assertEquals("something may be missing", Happened(emptyList(), "c41e07d2b6f98a55-0", 1797801000000, false, false, 1797801049282), told("gap"))
        assertEquals("the same place comes back", Happened(emptyList(), "5b0c9e2f7a1d4c38-1f4", 1797800931004, true, false, 1797801049282), told("nothing"))
        fun changed(name: String, value: Any?) = reply("happened") { it.getJSONObject("data").put(name, value) }
        assertTrue(Happened.of(changed("more", true)).hasMore)
        // "Nothing happened" and "the whole time" are promises: they are never made out of an answer that nobody can read.
        for ((name, value) in listOf("agents" to null, "agents" to "x", "agents" to JSONArray("[7]"), "cursor" to null, "cursor" to 7, "since_ms" to null, "since_ms" to "x", "complete" to null, "complete" to "true", "more" to null, "more" to 1))
            assertThrows("$name $value", NotTheContract::class.java) { Happened.of(changed(name, value)) }
        fun row(name: String, value: Any?) = reply("happened") { it.getJSONObject("data").getJSONArray("agents").getJSONObject(0).put(name, value) }
        for ((name, value) in listOf("name" to null, "pin" to null, "process" to 7, "finished" to null, "finished" to "3", "finished_ms" to "x", "asked" to null, "ended_ms" to "x"))
            assertThrows("$name $value", NotTheContract::class.java) { Happened.of(row(name, value)) }
        assertEquals("never less than none", 0, Happened.of(row("finished", -1)).rows.first().finished)
        assertThrows(NotTheContract::class.java) { Happened.of(reply("happened") { it.remove("captured_ms") }) }
    }

    @Test fun theBoardOfTheOwner() {
        assertCall("board", Call.board())
        val rows = listOf(
            Board.Row("17", "Water the tomatoes before noon", false, "ada", null, Board.State.WORKING, 1797800989282, LookAlikes.NONE),
            Board.Row("16", "Count the seeds", false, "ben", "ada", Board.State.CHECKING, 1797797449282, LookAlikes.NONE),
        )
        assertEquals(Board("Garden", rows, false, 1, 1797801045282), Board.of(reply("board")))
        fun row(change: (JSONObject) -> Unit) = Board.of(reply("board") { change(it.getJSONObject("data").getJSONArray("tasks").getJSONObject(0)) }).rows.first()
        val cut = vector("board").getJSONObject("cut").getJSONObject("row")
        assertTrue(Board.of(reply("board") { it.getJSONObject("data").put("tasks", JSONArray(listOf(cut))) }).rows.single().isCut)
        assertEquals("a word of tomorrow", Board.State.OTHER, row { it.put("state", "resting") }.state)
        assertEquals("a checker that is not named", null, row { it.remove("checker") }.checker)
        assertEquals("never less than none", 0, Board.of(reply("board") { it.getJSONObject("data").put("left_out", -1) }).leftOut)
        for ((name, value) in listOf("id" to null, "title" to null, "title" to 7, "owner" to null, "state" to null, "state" to 7, "checker" to 7, "changed_ms" to null, "changed_ms" to "x"))
            assertThrows("$name $value", NotTheContract::class.java) { row { it.put(name, value) } }
        for ((name, value) in listOf("name" to null, "tasks" to null, "tasks" to JSONArray("[7]"), "more" to null, "more" to "false", "left_out" to null, "left_out" to "1", "written_ms" to null))
            assertThrows("$name $value", NotTheContract::class.java) { Board.of(reply("board") { it.getJSONObject("data").put(name, value) }) }
    }

    @Test fun theFeedOfTheOwner() {
        assertCall("feed", Call.feed(after = "1f4-5b0c9e2f7a1d4c38"))
        assertEquals("the newest", "/v2/feed", Call.feed().target)
        assertEquals("an id is another program's own", "/v2/feed?before=m%2F1%20%26", Call.feed(before = "m/1 &").target)
        val messages = listOf(
            Feed.Message("m-204", "ada", "ben", "The tomatoes are done. Can you look at them?", false, 1797800999282, null, true, true, LookAlikes.NONE),
            Feed.Message("m-205", "ben", "ada", "Tomorrow.", false, 1797801029282, "m-204", false, false, LookAlikes.NONE),
        )
        assertEquals(Feed("Garden", messages, "2c8-0f3a77c1b2d94e60", true, true, 0), Feed.of(reply("feed")))
        assertEquals("begun anew", Feed("Garden", emptyList(), "0-9a1be5f0c2d73846", false, false, 0), Feed.of(reply("feed") { it.put("data", vector("feed").getJSONObject("anew").getJSONObject("data")) }))
        fun first(change: (JSONObject) -> Unit) = Feed.of(reply("feed") { change(it.getJSONObject("data").getJSONArray("messages").getJSONObject(0)) }).messages.first()
        // Only a plain yes says that somebody has looked at who sent it. Only a plain no says that nobody was woken.
        for (value in listOf(null, JSONObject.NULL, "true", 1, false)) assertFalse("$value", first { it.put("checked", value) }.isChecked)
        for (value in listOf(null, JSONObject.NULL, "false", 0)) assertNull("$value", first { it.put("reaches", value) }.reaches)
        assertEquals("lines stay lines", "a\nb", first { it.put("text", "a\nb") }.text)
        assertTrue(first { it.put("cut", true) }.isCut)
        for ((name, value) in listOf("id" to null, "from" to null, "to" to 7, "text" to null, "sent_ms" to "x", "answers" to 7))
            assertThrows("$name $value", NotTheContract::class.java) { first { it.put(name, value) } }
        for ((name, value) in listOf("messages" to null, "cursor" to null, "complete" to null, "complete" to "true", "earlier" to null, "left_out" to null))
            assertThrows("$name $value", NotTheContract::class.java) { Feed.of(reply("feed") { it.getJSONObject("data").put(name, value) }) }
    }

    /** The reading itself is told by the question of an agent; the two lists of the owner carry the same. */
    @Test fun aWordOnTheBoardThatIsNotWhatItSeems() {
        val sent = vector("agents").getJSONArray("look_alikes")
        val known = LookAlikes(listOf(LookAlike("\u0440\u0430ypal", "\u0440\u0430", LookAlike.Script.CYRILLIC, "paypal")), hasUnreadable = false)
        val title = Board.of(reply("board") { it.getJSONObject("data").getJSONArray("tasks").getJSONObject(0).put("look_alikes", sent) }).rows.first()
        val text = Feed.of(reply("feed") { it.getJSONObject("data").getJSONArray("messages").getJSONObject(0).put("look_alikes", sent) }).messages.first()
        assertEquals(known to known, title.lookAlikes to text.lookAlikes)
    }

    @Test fun whatIsNotCommittedInAFolder() {
        assertCall("changes", Call.changes(agent))
        fun list(change: (JSONObject) -> Unit = {}) = Changes.of(reply("changes") { change(it.getJSONObject("data")) })
        val list = list()
        assertEquals(listOf("~/work/garden", "main", "3f2a9c1", "The first bee flies"), listOf(list.folder, list.branch, list.base!!.commit, list.base.title))
        assertEquals(listOf("CHANGED", "NEW", "RENAMED", "DELETED", "CHANGED", "NEW"), list.files.map { it.state.name })
        assertEquals("a picture has none, and of a secret one nothing is asked", listOf(true, true, true, true, false, false), list.files.map { it.hasLines })
        assertEquals("src/box.py" to null, list.files[2].was to list.files[0].was)
        assertEquals((12 to 3) to (null to null), (list.files[0].added to list.files[0].removed) to (list.files[4].added to list.files[4].removed))
        assertNull(list { it.put("base", JSONObject.NULL) }.base)
        assertNull(list { it.put("branch", JSONObject.NULL) }.branch)
        fun first(name: String, value: Any?) = list { it.getJSONArray("files").getJSONObject(0).put(name, value) }.files[0]
        assertEquals(ChangedFile.State.OTHER, first("state", "of tomorrow").state)
        for (word in listOf(true, JSONObject.NULL, "false", 0, null)) assertTrue("whatever is no plain no is a secret: $word", first("secret", word).run { isSecret && !hasLines })
        assertEquals("a sign that turns the writing never reaches the page", "a b", first("name", "a\u202Eb").name)
        for ((name, value) in listOf("id" to null, "name" to 7, "binary" to "no", "stamp" to null, "added" to "12", "was" to 7)) assertThrows("$name $value", NotTheContract::class.java) { first(name, value) }
        for ((name, value) in listOf("files" to null, "files" to "none", "more" to null, "folder" to null, "base" to "x")) assertThrows("$name $value", NotTheContract::class.java) { list { it.put(name, value) } }
    }

    private fun commands(all: List<Any?>) = HerCommand.all(reply("commands") { it.getJSONObject("data").put("commands", JSONArray(all)) })
    private fun command(vararg fields: Pair<String, Any?>) = JSONObject().apply { for ((name, value) in fields) put(name, value) }

    @Test fun herCommands() {
        assertCall("commands", Call.commands(agent))
        val all = HerCommand.all(reply("commands"))
        assertEquals(listOf("release", "review", "docs:look-up"), all.map { it.name })
        assertEquals(listOf(HerCommand.Origin.PROJECT, HerCommand.Origin.OWNER, HerCommand.Origin.OTHER), all.map { it.origin })
        assertEquals(listOf("[version]", null, null), all.map { it.hint })
        assertEquals("Reads the changes of today.", all[1].about)
        for (word in listOf(null, "none", 7)) assertThrows("$word", NotTheContract::class.java) { HerCommand.all(reply("commands") { it.getJSONObject("data").put("commands", word) }) }
    }

    /** A tap puts the name into the field, so nothing else may stand in it. */
    @Test fun aNameThatIsNoneIsLeftOutAndHidesNoOther() {
        val bad = listOf("", "a b", "a\nb", "/a", "a;rm", "a\u202Eb", "a\u200B", "a\u3164b", "a\uD800", "$(x)", "a".repeat(101))
        val all = commands(bad.map { command("name" to it, "about" to "", "of" to "owner") } + listOf(command("about" to "no name"), command("name" to 7), "no command", JSONObject.NULL, command("name" to "derle.şimdi_2:a-b", "of" to "project")))
        assertEquals(listOf("derle.şimdi_2:a-b"), all.map { it.name })
        assertEquals("" to null, all[0].about to all[0].hint)
        assertEquals("the longest name", 1, commands(listOf(command("name" to "a".repeat(100)))).size)
    }

    @Test fun theWordsOfAStrangerAreShownAsTheyAreSeen() {
        val all = commands(listOf(command("name" to "a", "about" to "Safe\u202E and\n\nquiet " + "x".repeat(400), "hint" to " \u200B ", "of" to "tomorrow"), command("name" to "a", "about" to "twice", "of" to "owner")))
        assertEquals("the same name stands once", 1, all.size)
        assertTrue(all[0].about, all[0].about.startsWith("Safe and quiet xxx"))
        assertEquals(200, all[0].about.length)
        assertEquals("no letter is cut in two", "🐝".repeat(200), commands(listOf(command("name" to "a", "about" to "🐝".repeat(300))))[0].about)
        assertNull(all[0].hint)
        assertEquals("a word of tomorrow is not the owner's", HerCommand.Origin.OTHER, all[0].origin)
        assertEquals(300, commands((0 until 400).map { command("name" to "c$it", "of" to "owner") }).size)
    }

    @Test fun theLinesOfOneFile() {
        assertCall("change", Call.change(agent, "5b1c0a9d3e7f24685b1c0a9d3e7f2468"))
        fun one(change: (JSONObject) -> Unit = {}) = Change.of(reply("change") { change(it.getJSONObject("data")) })
        fun piece(old: Int, new: Int, vararg lines: String) = JSONObject(mapOf("from_old" to old, "from_new" to new, "lines" to JSONArray(lines.map { JSONObject(mapOf("mark" to it.take(1), "text" to it.drop(1))) })))
        val lines = one().pieces.single()
        assertEquals(listOf(Change.Mark.BOTH, Change.Mark.GONE, Change.Mark.ADDED, Change.Mark.ADDED), lines.map { it.mark })
        assertEquals(listOf(10, 11, null, null) to listOf(10, null, 11, 12), lines.map { it.old } to lines.map { it.new })
        // One that came moves the new side alone, one that went the old side alone.
        val mixed = one { it.put("pieces", JSONArray(listOf(piece(5, 7, "+a", "-b", "+c", " d", "-e"), piece(40, 41, " \tx\u202Ey")))) }.pieces
        assertEquals(listOf(null, 5, null, 6, 7) to listOf(7, null, 8, 9, null), mixed[0].map { it.old } to mixed[0].map { it.new })
        assertEquals(Change.Line(Change.Mark.BOTH, "    x y", 40, 41), mixed[1].single())
        assertThrows("an unknown mark is no line that stayed", NotTheContract::class.java) { one { it.put("pieces", JSONArray(listOf(piece(1, 1, "?x")))) } }
        assertEquals(listOf(true, false, false), listOf(true, false, null).map { word -> one { it.put("crlf", word) }.endsAsOnWindows })
        for (name in listOf("cut", "altered", "pieces", "file")) assertThrows(name, NotTheContract::class.java) { one { it.remove(name) } }
    }

    /** A warning is never lost, and never hides the lines. */
    @Test fun aWordThatIsNotWhatItSeemsIsNamed() {
        fun look(change: (JSONObject) -> Unit = {}) = Change.of(reply("change") { change(it.getJSONObject("data")) }).also { assertTrue(it.pieces.isNotEmpty()) }.lookAlikes
        val known = look().known.single()
        assertEquals(LookAlike.Script.CYRILLIC to "paypal", known.script to known.reads)
        assertTrue("it is written otherwise", known.written != known.reads && !look().hasUnreadable)
        val good = JSONObject(mapOf("word" to "x", "letters" to "x", "script" to "Klingon", "reads" to "y"))
        val half = look { it.put("look_alikes", JSONArray(listOf(good, JSONObject(mapOf("word" to "x")), "y"))) }
        assertEquals(listOf(LookAlike.Script.OTHER) to true, half.known.map { it.script } to half.hasUnreadable)
        for (strange in listOf("x", 7, JSONObject(mapOf("word" to "x")))) assertTrue("$strange", look { it.put("look_alikes", strange) }.run { hasUnreadable && !isEmpty })
        for (nothing in listOf(null, JSONObject.NULL, JSONArray())) assertTrue("$nothing", look { it.put("look_alikes", nothing) }.isEmpty)
    }

    @Test fun aFileThatCannotBeReadNeverHidesTheTalk() {
        fun files(value: Any) = TalkPage.of(reply("talk-files") { it.getJSONObject("data").getJSONArray("items").getJSONObject(0).put("files", value) }).items.single().run {
            assertEquals("the words stay", "Bu çiçek ne?", text)
            files
        }
        val good = TalkFile("Garden.jpg", FileKind.JPEG)
        for (odd in listOf("null", "7", "\"x.jpg\"", "[]", "{}", """{"kind":"jpeg"}""", """{"name":null,"kind":"jpeg"}""", """{"name":7,"kind":"jpeg"}""", """{"name":"x"}""", """{"name":"x","kind":7}"""))
            assertEquals(odd, listOf(good, good), files(JSONArray("""[{"name":"Garden.jpg","kind":"jpeg"},$odd,{"name":"Garden.jpg","kind":"jpeg"}]""")))
        assertEquals("a kind of tomorrow is a file all the same", listOf(TalkFile("x", FileKind.OTHER)), files(JSONArray("""[{"name":"x","kind":"a_new_word"}]""")))
        for (none in listOf(JSONObject.NULL, "x", 7, JSONObject())) assertEquals("$none", emptyList<TalkFile>(), files(none))
    }

    // ---- no

    private val refusals = mapOf(
        "agent-ended" to Refusal.Kind.AGENT_ENDED, "bad-file" to Refusal.Kind.BAD_FILE, "bad-request" to Refusal.Kind.BAD_REQUEST, "bad-text" to Refusal.Kind.BAD_TEXT, "busy" to Refusal.Kind.BUSY, "changed" to Refusal.Kind.CHANGED,
        "clock" to Refusal.Kind.CLOCK, "kovan-failed" to Refusal.Kind.KOVAN_FAILED, "no-board" to Refusal.Kind.NO_BOARD, "no-claude" to Refusal.Kind.NO_CLAUDE, "no-change" to Refusal.Kind.NO_CHANGE, "no-file" to Refusal.Kind.NO_FILE, "no-repository" to Refusal.Kind.NO_REPOSITORY, "too-slow" to Refusal.Kind.TOO_SLOW, "no-project" to Refusal.Kind.NO_PROJECT, "no-room" to Refusal.Kind.NO_ROOM, "no-talk" to Refusal.Kind.NO_TALK, "not-found" to Refusal.Kind.NOT_FOUND,
        "not-introduced" to Refusal.Kind.NOT_INTRODUCED, "not-ready" to Refusal.Kind.NOT_READY, "question-changed" to Refusal.Kind.QUESTION_CHANGED, "refused" to Refusal.Kind.REFUSED,
        "pair-refused" to Refusal.Kind.PAIRING_REFUSED, "repeated" to Refusal.Kind.REPEATED, "too-long" to Refusal.Kind.TOO_LONG, "too-often" to Refusal.Kind.TOO_OFTEN, "too-many" to Refusal.Kind.TOO_MANY, "unauthorized" to Refusal.Kind.UNAUTHORIZED,
    )

    @Test fun everyNoIsKnown() {
        for ((name, kind) in refusals) {
            assertEquals(name, kind, reply(name).refusal!!.kind)
            assertThrows("$name brings nothing", NotTheContract::class.java) { reply(name).data }
            assertThrows("$name is no yes", NotTheContract::class.java) { reply(name).isSent }
        }
        assertEquals(1797801049282, reply("clock").refusal!!.nowMs)
        for (name in listOf("not-introduced", "not-ready", "refused")) {
            val words = vector(name).getJSONArray("why").texts()
            assertEquals(words.map { it.uppercase() }, words.map { why -> reply(name) { it.put("why", why) }.refusal!!.why!!.name })
        }
        assertEquals(listOf(Refusal.By.DESK, Refusal.By.PHONE), vector("question-changed").getJSONArray("by").texts().map { by -> reply("question-changed") { it.put("by", by) }.refusal!!.by })
        assertNull("nobody knows who", reply("question-changed") { it.remove("by") }.refusal!!.by)
    }

    @Test fun aNoThatIsNotInTheContractIsUnknown() {
        fun read(status: Int, body: String) = Reply.read(status, body.toByteArray())
        assertEquals(Refusal.Kind.UNKNOWN, read(409, """{"version":2,"error":"a_new_word"}""").refusal!!.kind)
        assertEquals("the word of another status", Refusal.Kind.UNKNOWN, read(500, """{"version":2,"error":"changed"}""").refusal!!.kind)
        assertEquals(Refusal.Why.UNKNOWN, read(409, """{"version":2,"error":"not_ready","why":"a_new_word"}""").refusal!!.why)
        for (body in listOf("", "no JSON", "[]", "{}", """{"version":1,"data":{}}""", """{"version":"2","data":{}}""", """{"version":2.5}"""))
            assertThrows(body, NotTheContract::class.java) { read(200, body) }
    }

    // ---- a phone that listens

    @Test fun whatAPhoneThatListensSaysAndHears() {
        val file = vector("listen")
        assertCall("listen", Call.listen("AAECAwQFBgcICQoLDA0ODw"))
        assertEquals("the first call names no state", "/v2/listen", Call.listen(null).target)
        val key = ByteArray(65) { 4 }
        for ((name, call) in listOf("on" to Call.listenOn(key), "off" to Call.listenOff())) {
            val asks = file.getJSONObject(name).getJSONObject("request")
            assertEquals(name, asks["method"] to asks["path"], call.method to call.path)
            assertEquals(name, asks.getJSONObject("body").keys().asSequence().toSet(), JSONObject(String(call.body)).keys().asSequence().toSet())
            val reply = file.getJSONObject(name).getJSONObject("reply")
            assertEquals(name == "on", Reply.read(reply.getInt("status"), reply.getJSONObject("body").toString().toByteArray()).listens)
            assertFalse("it is signed by the key that acts", call.listens)
        }
        assertEquals(base64url(key), JSONObject(String(Call.listenOn(key).body))["listen_key"])
        val said = file.getJSONObject("reply").getJSONObject("body").toString()
        assertEquals(Waits("Q1p6b3R0ZXN0d29yZHRlcw", true), Waits.of(said.toByteArray()))
        for (odd in listOf("{}", "no", """{"turn":"Q1p6b3R0ZXN0d29yZHRlcw","waits":2}""", """{"turn":"Q1p6b3R0ZXN0d29yZHRlcw","waits":true}""", """{"turn":"short","waits":1}""", """{"turn":7,"waits":1}"""))
            assertThrows(odd, NotTheContract::class.java) { Waits.of(odd.toByteArray()) }
    }

    /** Another beginning of the text, and one door for one of them: neither key can be made to sign for the other. */
    @Test fun neitherKeySignsForTheOther() {
        val texts = mutableListOf<String>()
        val key = object : PhoneKey { override val publicKey = ByteArray(65); override fun sign(text: ByteArray) = text.also { texts += String(it) } }
        val acts = RequestSigner("0123456789abcdef", "ab".repeat(32), key)
        val listens = RequestSigner("0123456789abcdef", "ab".repeat(32), key, purpose = Purpose.LISTENS)
        listens.headers(Call.listen(null))
        acts.headers(Call.agents())
        assertEquals(listOf("kovan-app-listen-1", "kovan-app-v2"), texts.map { it.lines().first() })
        assertThrows(IllegalStateException::class.java) { acts.headers(Call.listen(null)) }
        for (call in listOf(Call.agents(), Call.listenOn(ByteArray(65)), Call.listenOff(), Call.stop(agent, "0".repeat(32), "1"))) assertThrows(call.path, IllegalStateException::class.java) { listens.headers(call) }
        assertEquals("nothing else was signed", 2, texts.size)
    }

    // ---- the terminal

    @Test fun theWordsOfATerminal() {
        val file = vector("terminal")
        assertCall("terminal", Call.terminal(agent))
        assertEquals(file.getJSONObject("with_size").getString("query"), Call.terminal(agent, 60, 30).query)
        val shell = AgentId(agent.pin, "4250.1797800000500000")
        assertEquals(file.getJSONObject("shell_again").getString("query"), Call.terminal(shell, asShell = true).query)
        assertEquals("columns=60&pin=${agent.pin}&process=${agent.process}&rows=30&shell=1", Call.terminal(agent, 60, 30, asShell = true).query)
        assertEquals(TerminalWord.Open(200, 50, fits = true, isShell = true), TerminalWord.read(file.getJSONObject("shell_open").toString()))
        val said = file.getJSONArray("host_to_phone").let { all -> (0 until all.length()).map { TerminalWord.read(all.getJSONObject(it).toString()) } }
        assertEquals(
            listOf(TerminalWord.Open(200, 50, fits = true), TerminalWord.Pane(180, 50), TerminalWord.Present(20480),
                TerminalWord.Fitted(true, null), TerminalWord.Fitted(false, TerminalWord.FitWhy.CHANGED), TerminalWord.End(TerminalWord.EndWhy.AGENT_ENDED),
                TerminalWord.End(TerminalWord.EndWhy.REFUSED, Refusal.Why.MANAGED), TerminalWord.End(TerminalWord.EndWhy.LATE)),
            said,
        )
        val ends = file.getJSONArray("end_why").texts()
        assertEquals(ends.map { it.uppercase() }, ends.map { (TerminalWord.read("""{"t":"end","why":"$it"}""") as TerminalWord.End).why.name })
        val unfit = file.getJSONArray("fitted_why").texts()
        assertEquals(unfit.map { it.uppercase() }, unfit.map { (TerminalWord.read("""{"t":"fitted","on":false,"why":"$it"}""") as TerminalWord.Fitted).why!!.name })
        assertEquals(TerminalWord.Fitted(false, TerminalWord.FitWhy.UNKNOWN), TerminalWord.read("""{"t":"fitted","on":false,"why":"a_new_word"}"""))
        assertEquals("an older computer cannot", TerminalWord.Open(80, 24, fits = false), TerminalWord.read("""{"t":"open","columns":80,"rows":24}"""))
        for (strange in listOf("""{"t":"fitted","on":"true"}""", """{"t":"a_new_word"}""", "no JSON", """{"t":"present","bytes":-1}""", """{"t":"open"}""")) assertNull(strange, TerminalWord.read(strange))
        assertEquals("a strange end is an end", TerminalWord.End(TerminalWord.EndWhy.UNKNOWN), TerminalWord.read("""{"t":"end","why":"a_new_word"}"""))

        val ours = listOf(PhoneWord.size(60, 30), PhoneWord.seen(false), PhoneWord.drawn(123456), PhoneWord.fit(54, 46), PhoneWord.fitNoMore()).map { plain(JSONObject(it)) }
        assertEquals(plain(file.getJSONArray("phone_to_host")), ours)
        val limits = file.getJSONObject("limits")
        val (columns, rows) = listOf("columns", "rows").map { limits.getJSONArray(it) }
        assertEquals("columns=${columns[0]}&pin=1&process=1&rows=${rows[0]}", Call.terminal(AgentId("1", "1"), 1, 1).query)
        assertEquals("columns=${columns[1]}&pin=1&process=1&rows=${rows[1]}", Call.terminal(AgentId("1", "1"), 9999, 9999).query)
        val (widths, heights) = listOf("fit_columns", "fit_rows").map { limits.getJSONArray(it) }
        assertEquals(listOf(widths[0], heights[0], widths[1], heights[1]),
            listOf(PhoneWord.fit(1, 1), PhoneWord.fit(9999, 9999)).map(::JSONObject).flatMap { listOf(it["columns"], it["rows"]) })
        assertEquals(limits.getInt("message_bytes"), PhoneWord.LARGEST)
    }

    @Test fun keysCarryTheirTime() {
        fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val keys = vector("terminal").getJSONObject("keys")
        assertArrayEquals(hex(keys.getString("message_hex")), PhoneWord.keys(hex(keys.getString("terminal_hex")), keys.getLong("at_ms")).single())
        val long = ByteArray(PhoneWord.LARGEST) { it.toByte() }
        val parts = PhoneWord.keys(long, 7)
        assertEquals(listOf(PhoneWord.LARGEST, 16), parts.map { it.size })
        assertArrayEquals(long, parts.map { it.copyOfRange(8, it.size) }.reduce(ByteArray::plus))
        assertTrue(PhoneWord.keys(ByteArray(0), 7).isEmpty())
    }

    // ---- for whom a computer sends alerts on

    /** The rest of this file is between an iPhone and its computers. */
    @Test fun forWhomTheComputerSendsAlertsOn() {
        val file = vector("pass")
        fun said(name: String, change: (JSONObject) -> Unit = {}) = file.getJSONObject(name).getJSONObject("reply").let { Reply.read(it.getInt("status"), JSONObject(it.getJSONObject("body").toString()).also(change).toString().toByteArray()) }
        assertCall("pass", Call.passes(), file.getJSONObject("list").getJSONObject("request"))
        assertCall("pass", Call.endPassing("cf0931e168b49e98"), file.getJSONObject("end").requests().last())
        assertEquals(listOf(PassedOn("cf0931e168b49e98", "garden-pc", "My iPhone", true, "b2".repeat(32))), PassedOn.all(said("list")))
        assertTrue(said("end").isEnded)
        assertFalse("another word is no yes", said("end") { it.put("result", "unknown") }.isEnded)
        val good = file.getJSONObject("list").getJSONObject("reply").getJSONObject("body").getJSONArray("passes_for").getJSONObject(0)
        fun row(change: JSONObject.() -> Unit) = JSONObject(good.toString()).apply(change)
        val rows = listOf(row { put("id", "short") }, row { remove("id") }, row { put("mine", "true") }, "no row", JSONObject.NULL, good, good, row { put("id", "0".repeat(16)); put("name", "a\u202Eb"); put("mine", false) })
        assertEquals("one that cannot be read hides no other", listOf("garden-pc" to true, "a b" to false), PassedOn.all(said("list") { it.put("passes_for", JSONArray(rows)) }).map { it.name to it.isMine })
        for (odd in listOf(null, "none", 7)) assertThrows("$odd", NotTheContract::class.java) { PassedOn.all(said("list") { it.put("passes_for", odd) }) }
        for (odd in listOf(null, "short", 7)) assertEquals("the row can be ended all the same", "", PassedOn.all(said("list") { it.put("passes_for", JSONArray(listOf(row { put("for", odd) }))) }).single().fingerprint)
    }

    /** A new file of the contract fails here until this app reads it. */
    @Test fun noFileOfTheContractIsLeftOut() {
        val read = refusals.keys + setOf("agent-close", "agent-new", "agents", "alert", "alerts", "answer", "board", "change", "changes", "check", "commands", "feed", "file", "file-limits", "given", "happened", "introduce", "kept", "lines", "listen", "machines", "pair-claim", "pair-paired", "pass", "projects", "say", "say-files", "signature", "stop", "talk", "talk-files", "task-drop", "task-files", "task-new", "tasks", "terminal")
        assertEquals(folder.listFiles()!!.map { it.nameWithoutExtension }.toSet(), read)
        assertEquals(64, read.size)
    }

    private companion object {
        /** SHA-256 of the five bytes FF D8 FF 00 0A, by another program. */
        const val DIGEST = "b1fe42f3bf098a42773bcaad527bd3416a0b8b5f0e00610aa022d217b36d3b05"
    }
}
