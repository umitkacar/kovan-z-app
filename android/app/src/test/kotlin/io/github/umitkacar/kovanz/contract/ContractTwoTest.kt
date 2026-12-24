package io.github.umitkacar.kovanz.contract

import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.IntroduceResult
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

    private fun callWith(call: Call, body: String) = Call::class.java.declaredConstructors.single { it.parameterCount == 4 }.apply { isAccessible = true }
        .newInstance(call.method, call.path, call.query, body.toByteArray()) as Call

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
        assertEquals(Reach(agent, hasTalk = true, refusal = null, asks = false, question = null, screen = emptyList(), turn = "1797801012345", closes = true, moment = "9f86d081884c7d65", folder = "~/work/garden"), works)
        assertEquals("nothing to stop", listOf(null, null), listOf(asks.turn, shell.turn))
        assertTrue(works.canType && asks.canType && asks.asks)
        assertEquals(
            Question("5d41402abc4b2a76", "Run this command?", "Run the tests", "swift test", isCut = false, isAltered = false, isAnswerable = true,
                listOf(Question.Choice(1, "Yes", Question.Role.ALLOW), Question.Choice(2, "No", Question.Role.DENY))),
            asks.question,
        )
        assertEquals(4, asks.screen.size)
        assertEquals(Refusal.Why.NO_PROCESS, shell.refusal)
        assertTrue(!shell.canType && shell.agent == null)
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

    // ---- a message and an answer

    @Test fun aMessageAndAnAnswer() {
        assertCall("say", calls[2])
        assertCall("answer", Call.answer(AgentId("4242.1797800000.0.1.1.4251", "4271.1797800200000000"), "7A2B3C4D-5E6F-4071-8293-A4B5C6D7E8F9", "5d41402abc4b2a76", 2))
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
        assertCall("agent-new", Call.begin("3C1D2E4F-5A6B-4C7D-8E9F-0123456789AB", "3f2a9c1e5b7d4860"))
        assertEquals(Task.Agent("kovan-garden", AgentId("4242.1797800000.7.7.9.4301", "4301.1797801050000000")), Task.Agent.begun(reply("agent-new")))
        assertNull("she runs, and nobody can name her yet", Task.Agent.begun(reply("agent-new") { it.put("agent", JSONObject.NULL) }))
        for (odd in listOf("name", "pin", "process")) assertThrows(odd, NotTheContract::class.java) { Task.Agent.begun(reply("agent-new") { it.getJSONObject("agent").remove(odd) }) }
        assertThrows(NotTheContract::class.java) { Task.Agent.begun(reply("agent-new") { it.put("agent", "her") }) }
    }

    @Test fun herEnd() {
        val her = AgentId("4242.1797800000.7.7.9.4301", "4301.1797801050000000")
        assertCall("agent-close", Call.close(her, "3C1D2E4F-5A6B-4C7D-8E9F-0123456789AB", "9f86d081884c7d65"))
        assertEquals(listOf(true, false), vector("agent-close").getJSONArray("result").texts().map { result -> reply("agent-close") { it.put("result", result) }.isClosed })
        assertThrows(NotTheContract::class.java) { reply("agent-close") { it.remove("result") }.isClosed }
    }

    /** What stands beside her about an end: only the plain word says yes, and what cannot be read offers nothing. */
    @Test fun whetherSheCanBeEnded() {
        fun works(change: (JSONObject) -> Unit) = Session.all(reply("agents") { change(it.getJSONObject("data").getJSONArray("sessions").getJSONObject(0).getJSONArray("panes").getJSONObject(0).getJSONObject("reach")) }).single().panes[0].reach!!
        assertEquals(true to false, works {}.run { closes to runsBehind })
        assertTrue(works { it.put("background", true) }.runsBehind)
        for (odd in listOf("true", 1, JSONObject.NULL)) assertFalse("$odd", works { it.put("closes", odd) }.closes)
        for (odd in listOf("", 7, JSONObject.NULL)) assertNull("$odd", works { it.put("moment", odd) }.moment)
        assertNull(works { it.remove("folder") }.folder)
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
        val whys = file.getJSONObject("why").let { it.getJSONArray("waiting").texts() + it.getJSONArray("unknown").texts() }
        assertEquals("every reason of the contract, and one of tomorrow", whys.map { it.uppercase() } + "OTHER", Task.Why.entries.sortedBy { whys.indexOf(it.name.lowercase()).let { at -> if (at < 0) 99 else at } }.map { it.name })
        for (why in whys) assertEquals(why.uppercase(), task { it.put("why", why) }.why!!.name)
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
        assertCall("task-new", Call.give(id, project, text))
        assertEquals(plain(new.getJSONObject("to_one").getJSONObject("agent")), plain(JSONObject(String(Call.give(id, project, text, agent).body)).getJSONObject("agent")))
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
        assertEquals(FileLimits(mapOf(FileKind.JPEG to 10_000_000L, FileKind.PDF to 10_000_000L, FileKind.PNG to 10_000_000L, FileKind.TEXT to 250_000L), 4), FileLimits.of(reply("file-limits")))
        val tomorrow = FileLimits.of(reply("file-limits") { it.getJSONObject("limits").put("a_new_kind", 5).put("gone", 5).remove("pdf") })
        assertEquals("a kind that this app cannot send is no kind to choose", setOf(FileKind.JPEG, FileKind.PNG, FileKind.TEXT), tomorrow.largest.keys)
        assertThrows(NotTheContract::class.java) { FileLimits.of(reply("file-limits") { it.getJSONObject("limits").put("jpeg", "much") }) }
        assertEquals("an older one", Refusal.Kind.NOT_FOUND, reply("not-found").refusal!!.kind)
    }

    @Test fun filesGoWithAMessageAndStandInTheTalk() {
        assertCall("say-files", Call.say(agent, "A4C81F02-3E5D-4B79-8C60-1D2E3F405162", "Bu çiçek ne?", listOf("0B2E9C54-6D1A-4F0E-9A57-3C1D2E4F5A6B", "7D2E4A10-93BC-4F58-B1C6-5E0F9A8B7C6D")))
        assertEquals(listOf(true, false), vector("say-files").getJSONArray("result").texts().map { result -> reply("say-files") { it.put("result", result) }.isSent })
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
        "clock" to Refusal.Kind.CLOCK, "kovan-failed" to Refusal.Kind.KOVAN_FAILED, "no-claude" to Refusal.Kind.NO_CLAUDE, "no-file" to Refusal.Kind.NO_FILE, "no-project" to Refusal.Kind.NO_PROJECT, "no-room" to Refusal.Kind.NO_ROOM, "no-talk" to Refusal.Kind.NO_TALK, "not-found" to Refusal.Kind.NOT_FOUND,
        "not-introduced" to Refusal.Kind.NOT_INTRODUCED, "not-ready" to Refusal.Kind.NOT_READY, "question-changed" to Refusal.Kind.QUESTION_CHANGED, "refused" to Refusal.Kind.REFUSED,
        "pair-refused" to Refusal.Kind.PAIRING_REFUSED, "repeated" to Refusal.Kind.REPEATED, "too-long" to Refusal.Kind.TOO_LONG, "too-many" to Refusal.Kind.TOO_MANY, "unauthorized" to Refusal.Kind.UNAUTHORIZED,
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

    /** A new file of the contract fails here until this app reads it, or until it is named among those that it reads later. */
    @Test fun noFileOfTheContractIsLeftOut() {
        val read = refusals.keys + setOf("agent-close", "agent-new", "agents", "alert", "alerts", "answer", "check", "file", "file-limits", "introduce", "lines", "machines", "pair-claim", "pair-paired", "projects", "say", "say-files", "signature", "stop", "talk", "talk-files", "task-drop", "task-files", "task-new", "tasks", "terminal")
        val later = setOf("board", "change", "changes", "commands", "feed", "given", "happened", "listen", "no-board", "no-change", "no-repository", "pass", "too-often", "too-slow")
        assertEquals(emptySet<String>(), read intersect later)
        assertEquals(folder.listFiles()!!.map { it.nameWithoutExtension }.toSet(), read + later)
        assertEquals(49 to 14, read.size to later.size)
    }

    private companion object {
        /** SHA-256 of the five bytes FF D8 FF 00 0A, by another program. */
        const val DIGEST = "b1fe42f3bf098a42773bcaad527bd3416a0b8b5f0e00610aa022d217b36d3b05"
    }
}
