package io.github.umitkacar.kovanz.link

import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.contract.Reply
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.EventListener
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.BufferedSink

/** No answer came that this app may believe. */
class NoAnswer(val why: Why, cause: Throwable? = null) : Exception(why.name, cause) {
    enum class Why {
        /** The call never left the phone, so it can go out again without doing anything twice. */
        NOT_SENT,
        /** Somebody answered who is not the paired computer. Nothing was said to them. */
        WRONG_COMPUTER,
        /** The line broke or stayed silent. The computer may have heard the call. */
        LINE,
    }
}

/** What came back, before anybody reads it. */
class Answer(val status: Int, val bytes: ByteArray) {
    val reply: Reply get() = Reply.read(status, bytes)
}

/**
 * The line to one computer. It is known by its certificate alone: no authority, no name and no other certificate counts.
 * No call follows a redirect, and none is sent a second time by itself.
 */
class PinnedLine(private val address: Address, fingerprint: String, timeoutMs: Long = 10_000, lifeMs: Long = LIFE_MS) {
    private val client = Pin(fingerprint).let { pin ->
        OkHttpClient.Builder()
            .sslSocketFactory(SSLContext.getInstance("TLS").apply { init(null, arrayOf(pin), null) }.socketFactory, pin)
            .hostnameVerifier(pin)
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            // Here the line stands already. A call that was signed before it had one could be too late for the computer when it goes.
            .addNetworkInterceptor { chain ->
                val headers = try { chain.request().tag(Sent::class.java)?.headers?.invoke().orEmpty() } catch (e: Exception) { throw Unsigned(e) }
                val answer = chain.proceed(chain.request().newBuilder().apply { headers.forEach { (name, value) -> header(name, value) } }.build())
                // A 503 that says to come again in 0 seconds sends OkHttp off a second time, whatever the line above says.
                answer.newBuilder().removeHeader("Retry-After").build()
            }
            .proxy(Proxy.NO_PROXY)
            // OkHttp lets five go to one computer. How many may, and who goes first, is said by [places].
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = PLACES })
            // The computer hangs up after each answer and does not say so. Kept for the next call, such a line would swallow it.
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS).readTimeout(timeoutMs, TimeUnit.MILLISECONDS).writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(2 * timeoutMs, TimeUnit.MILLISECONDS)
            .eventListener(object : EventListener() {
                override fun requestHeadersStart(call: okhttp3.Call) { call.request().tag(Sent::class.java)?.isSent = true }
            })
            .build()
    }
    private val places = Places(PLACES, KEPT)

    /** For what takes longer than a word. */
    private val carrier by lazy {
        client.newBuilder().readTimeout(6 * timeoutMs, TimeUnit.MILLISECONDS).writeTimeout(6 * timeoutMs, TimeUnit.MILLISECONDS).callTimeout(12 * timeoutMs, TimeUnit.MILLISECONDS).build()
    }

    /** Longer than the computer lets a call wait for news (contract: 240 seconds). After that the line is dead. */
    private val waiter by lazy { client.newBuilder().readTimeout(30 * timeoutMs, TimeUnit.MILLISECONDS).callTimeout(33 * timeoutMs, TimeUnit.MILLISECONDS).build() }

    /** The same trust, and the same patience until it is open. */
    private val opening by lazy { client.newBuilder().pingInterval(lifeMs, TimeUnit.MILLISECONDS).build() }

    /** One WebSocket. [headers] are those of this very call, as for [send]. */
    fun open(call: Call, headers: Map<String, String>, ears: WebSocketListener): WebSocket {
        ThisVersion.check(call)
        return opening.newWebSocket(request(call, headers, Sent { emptyMap() }), ears)
    }

    private class Sent(val headers: () -> Map<String, String>) { @Volatile var isSent = false }

    /** OkHttp hands on only what is an [IOException], and anything else would end the app. */
    private class Unsigned(val why: Exception) : IOException(why)

    /** What writes says so to OkHttp too: this body can go out one time only. */
    private class OnlyOnce(private val bytes: ByteArray, private val kind: MediaType) : RequestBody() {
        override fun contentType() = kind
        override fun contentLength() = bytes.size.toLong()
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) { sink.write(bytes) }
    }

    /** [headers] is asked for once, when the call has its line. What it throws comes out here, and then nothing has left the phone. */
    suspend fun send(call: Call, headers: () -> Map<String, String> = { emptyMap() }): Answer {
        ThisVersion.check(call)
        return places.hold(call.holdsBack) { sendNow(call, headers) }
    }

    private suspend fun sendNow(call: Call, headers: () -> Map<String, String>): Answer = suspendCancellableCoroutine { waiting ->
        val sent = Sent(headers)
        val largest = if (call.bringsFile) GivenFile.LARGEST else LARGEST
        val going = (if (call.listens) waiter else if (call.isLong) carrier else client).newCall(request(call, emptyMap(), sent))
        waiting.invokeOnCancellation { going.cancel() }
        going.enqueue(object : Callback {
            override fun onFailure(call: okhttp3.Call, e: IOException) = waiting.resumeWith(Result.failure(causes(e).firstNotNullOfOrNull { it as? Unsigned }?.why ?: NoAnswer(why(e, sent), e)))
            override fun onResponse(call: okhttp3.Call, response: Response) = waiting.resumeWith(runCatching {
                try { response.use { Answer(it.code, all(it, largest)) } } catch (e: IOException) { throw NoAnswer(NoAnswer.Why.LINE, e) }
            })
        })
    }

    private fun request(call: Call, headers: Map<String, String>, sent: Sent): Request {
        val url = checkNotNull(address.url(call.target))
        // What was signed is what goes out, letter by letter.
        check(url.encodedPath == call.path && url.encodedQuery.orEmpty() == call.query)
        return Request.Builder().url(url).tag(Sent::class.java, sent).header("Accept", "application/json").header("Connection", "close")
            // Otherwise it would name the library and its version.
            .header("User-Agent", "Hive-Z")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .method(call.method, if (call.method == "POST") OnlyOnce(call.body, if (call.isFile) BYTES else JSON) else null).build()
    }

    private fun causes(e: IOException) = generateSequence<Throwable>(e) { it.cause }.take(8)

    private fun why(e: IOException, sent: Sent) = when {
        causes(e).any { it is Pin.WrongComputer || it is SSLPeerUnverifiedException } -> NoAnswer.Why.WRONG_COMPUTER
        sent.isSent -> NoAnswer.Why.LINE
        // Also a line that broke while it was being built: a call goes over it only afterwards.
        else -> NoAnswer.Why.NOT_SENT
    }

    private fun all(response: Response, largest: Long): ByteArray {
        val source = response.body.source()
        if (source.request(largest + 1)) throw IOException()
        return source.readByteArray()
    }

    private companion object {
        const val LARGEST = 16L * 1024 * 1024
        /** The computer takes 32 lines from one phone (LINES_EACH of its http.py), and a terminal and the line that listens are among them. */
        const val PLACES = 24
        /** Of these, for what holds an agent back. */
        const val KEPT = 4
        /** A sign so often, and the line is lost when the answer to one has not come before the next: after 14 seconds at the
         *  latest. The computer waits 15 seconds for a sign of the phone. */
        const val LIFE_MS = 7_000L
        val JSON = "application/json".toMediaType()
        val BYTES = "application/octet-stream".toMediaType()
    }
}
