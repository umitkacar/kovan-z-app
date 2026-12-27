package io.github.umitkacar.kovanz.contract

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** The computer said no, and what for. A pair of status and word that this app does not know is [Kind.UNKNOWN]. */
data class Refusal(val kind: Kind, val why: Why? = null, val by: By? = null, val nowMs: Long? = null) {
    enum class Kind(val status: Int) {
        BAD_REQUEST(400), BAD_TEXT(400), BAD_FILE(400), UNAUTHORIZED(401), CLOCK(401), REPEATED(401), PAIRING_REFUSED(403), NOT_FOUND(404),
        AGENT_ENDED(409), CHANGED(409), NO_TALK(409), NOT_READY(409), QUESTION_CHANGED(409), REFUSED(409),
        NO_PROJECT(409), NO_REPOSITORY(409), NO_CHANGE(409), TOO_SLOW(409), TOO_MANY(409), BEGUN(409), OPEN(409), NO_FILE(409), NOT_INTRODUCED(409), NO_CLAUDE(409), NO_BOARD(409),
        TOO_LONG(413), TOO_OFTEN(429), NO_ROOM(507),
        KOVAN_FAILED(502), BUSY(503), UNKNOWN(0),
    }

    /**
     * Why she takes no message, why nobody can type to her from here, or ([OVER]) that the turn to stop has ended by itself.
     * [LATE]: the call was too long on its way, and nothing was done.
     * [NO_NAME] to [ITSELF]: why another computer cannot be introduced.
     * For a file: none of the kinds that a computer takes, a photo that says its [PLACE], or not the bytes that were signed.
     */
    enum class Why { QUESTION, WORKING, DRAFT, SCROLLED, SPLIT, MANAGED, NO_PROCESS, OLD_CORE, TOO_MANY, OVER, LATE, KIND, PLACE, BROKEN, NO_NAME, NO_WAY, NO_HOST, OFF, ITSELF, UNKNOWN }

    /** Who was faster with an answer. */
    enum class By { DESK, PHONE }
}

/** The answer is not one of contract version 2. Nothing is known from it, not even that nothing happened. */
class NotTheContract(what: String) : Exception(what)

/** What the computer answered: a [body], or a [refusal]. */
class Reply private constructor(val status: Int, val body: JSONObject, val refusal: Refusal?) {
    /** The reading itself. */
    val data: JSONObject get() = good().needObject("data")

    /** The computer's word for all that stands in this answer but the time. Null: it has none that can be sent back; an older one gives none. */
    val state: String? get() = good().text("state")?.takeIf(STATE::matches)
    /** Nothing is new since the answer with this [state], and nothing more is said. */
    val isSame: Boolean get() = good().isTrue("same")
    /** When the computer made the answer, by its own clock. */
    val capturedMs: Long? get() = good().number("captured_ms")

    /** True: it was done. False: the computer itself does not know, and the person looks at the terminal. */
    val isSent: Boolean get() = good().needText("result") == "sent"

    /** True: that turn is over. False: the key went out and nobody saw the end. */
    val isStopped: Boolean get() = good().needText("result") == "stopped"
    /** So many messages waited in her terminal, and she goes on with them. 0 also when the computer does not say it. */
    val queued: Int get() = good().number("queued")?.coerceIn(0, Int.MAX_VALUE.toLong())?.toInt() ?: 0

    /** True: she has ended. False: she was asked to end and still runs. */
    val isClosed: Boolean get() = good().needText("result") == "closed"

    /** Whether this phone may listen from now on. */
    val listens: Boolean get() = good().opt("listens") as? Boolean ?: throw NotTheContract("listens")

    /** A row of [PassedOn] is gone, also when it was not there any more. */
    val isEnded: Boolean get() = good().needText("result") == "ended"

    /** A task is gone from the computer's list, taken back or deleted; or a file is. */
    val isRemoved: Boolean get() = good().needText("result") in setOf("dropped", "forgotten")

    val claim: Claim get() = good(202).let { body ->
        if (body.needText("status") != "waiting") throw NotTheContract("status")
        Claim(body.needText("claim").also { if (!SECRET.matches(it)) throw NotTheContract("claim") }, body.needText("confirm_code").also { if (!CODE.matches(it)) throw NotTheContract("confirm_code") })
    }

    /** Null: the person at the computer has not answered yet. */
    val paired: Paired? get() = if (status == 202) null else good().let { Paired(it.needText("device_id").also { id -> if (!DEVICE.matches(id)) throw NotTheContract("device_id") }, it.text("server_name")) }

    internal fun good(status: Int = 200) = if (refusal == null && this.status == status) body else throw NotTheContract("status ${this.status}")

    /** The secret to ask with, and the six digits that the person compares with those on the computer. */
    data class Claim(val secret: String, val confirmCode: String)
    data class Paired(val deviceId: String, val computer: String?)

    companion object {
        private val CODE = Regex("[0-9]{6}")
        private val SECRET = Regex("[A-Za-z0-9_-]{43}")
        private val STATE = Regex("[A-Za-z0-9_-]{22}")
        /** What the computer calls this phone. It goes into a header of every call. */
        internal val DEVICE = Regex("[0-9a-f]{16}")

        fun read(status: Int, bytes: ByteArray): Reply {
            val body = try { JSONObject(String(bytes)) } catch (e: JSONException) { throw NotTheContract("JSON") }
            if (body.opt("version") != 2) throw NotTheContract("version")
            if (status == 200 || status == 202) return Reply(status, body, null)
            val kind = word<Refusal.Kind>(body.text("error"))?.takeIf { it.status == status } ?: Refusal.Kind.UNKNOWN
            val why = body.present("why")?.let { word<Refusal.Why>(it as? String) ?: Refusal.Why.UNKNOWN }
            return Reply(status, body, Refusal(kind, why, word<Refusal.By>(body.text("by")), body.number("now_ms")))
        }
    }
}

/** A word of the contract, such as `no_talk`, as one of this app's. Null: this app does not know it. */
internal inline fun <reified E : Enum<E>> word(text: String?): E? = enumValues<E>().firstOrNull { it.name.lowercase(java.util.Locale.ROOT) == text }

// org.json turns a number into a text and the text "true" into a yes. The contract does not: every kind is asked for by name.
internal fun JSONObject.text(name: String) = opt(name) as? String
internal fun JSONObject.number(name: String) = when (val value = opt(name)) { is Int -> value.toLong(); is Long -> value; else -> null }
internal fun JSONObject.isTrue(name: String) = opt(name) == true
/** There, and not null. */
internal fun JSONObject.present(name: String) = opt(name).takeUnless { it == JSONObject.NULL }
internal fun JSONObject.needText(name: String) = text(name) ?: throw NotTheContract(name)
internal fun JSONObject.needNumber(name: String) = number(name) ?: throw NotTheContract(name)
/** How many. Never less than none. */
internal fun JSONObject.needCount(name: String) = needNumber(name).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
internal fun JSONObject.needYesOrNo(name: String) = opt(name) as? Boolean ?: throw NotTheContract(name)
internal fun JSONObject.needObject(name: String) = opt(name) as? JSONObject ?: throw NotTheContract(name)
internal fun JSONObject.needList(name: String) = (opt(name) as? JSONArray ?: throw NotTheContract(name)).objects()
internal fun JSONArray.objects() = (0 until length()).map { opt(it) as? JSONObject ?: throw NotTheContract("a list") }
