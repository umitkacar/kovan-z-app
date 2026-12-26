package io.github.umitkacar.kovanz.talk

import android.annotation.SuppressLint
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Point
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.content.PdfPageLinkContent
import android.graphics.pdf.content.PdfPageTextContent
import android.graphics.pdf.models.selection.PageSelection
import android.graphics.pdf.models.selection.SelectionBoundary
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.RemoteException
import android.os.SharedMemory
import android.system.ErrnoException
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.contract.WebAddress
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Draws the pages of one PDF in a process of its own that has no right of the app: no files, no net, no key. What a file does to the
 * reader of the phone ends there: the app hears that the page cannot be drawn. It gets one open file and gives back pictures.
 *
 * Where the phone can read the words of a page, a second process does it, with a copy of the file: one that never ends with its words
 * stops no page.
 */
class PdfReader : Service() {
    override fun onBind(intent: Intent): IBinder = Pages()

    /** A page that is still being drawn, or never ends, goes along. */
    override fun onDestroy() = Process.killProcess(Process.myPid())

    private class Pages : Binder() {
        private var reader: PdfRenderer? = null
        private var words: PageReader? = null

        /** The phone's reader holds one page open at a time. */
        @Synchronized
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (reply == null) return false
            when (code) {
                OPEN -> reply.writeInt(open(ParcelFileDescriptor.CREATOR.createFromParcel(data)))
                DRAW -> {
                    val picture = draw(data.readInt(), data.readInt())
                    val isGiven = picture != null && attempt { SharedMemory.CREATOR.createFromParcel(data).use { room -> room.takes(picture) } } == true
                    reply.writeInt(if (isGiven) picture.width else 0)
                    reply.writeInt(if (isGiven) picture.height else 0)
                    picture?.recycle()
                }
                OPEN_WORDS -> reply.writeInt(if (openWords(ParcelFileDescriptor.CREATOR.createFromParcel(data))) 1 else 0)
                WORDS -> reply.writeString(attempt { words?.read(data.readInt()) { it.words() }?.cut(Marking.MOST_LETTERS) })
                ADDRESS -> reply.writeString(attempt { address(data.readInt(), Offset(data.readFloat(), data.readFloat()), data.readFloat()) })
                ADDRESSES -> attempt { addresses(data.readInt()) }.orEmpty().let { all -> reply.writeInt(all.size); all.forEach(reply::writeString) }
                MARK -> {
                    val found = attempt { mark(data.readInt(), Offset(data.readFloat(), data.readFloat()), Offset(data.readFloat(), data.readFloat())) }
                    reply.writeString(found?.first)
                    reply.writeFloatArray(found?.second)
                }
                else -> return super.onTransact(code, data, reply, flags)
            }
            return true
        }

        /** How many pages. 0: none that can be read, or one that wants a password. Nobody is asked for it. */
        private fun open(file: ParcelFileDescriptor): Int = attempt { PdfRenderer(file).also { reader = it }.pageCount } ?: 0

        private fun SharedMemory.takes(picture: Bitmap): Boolean {
            if (picture.byteCount > size) return false
            val room = try { mapReadWrite() } catch (_: ErrnoException) { return false }
            try { picture.copyPixelsToBuffer(room) } finally { SharedMemory.unmap(room) }
            return true
        }

        private fun draw(page: Int, width: Int): Bitmap? = attempt {
            reader?.openPage(page)?.use { leaf ->
                val shape = leaf.width.toFloat() / leaf.height
                // A very long page is drawn with fewer dots, and stays as wide.
                val wide = minOf(width, sqrt(GivenInside.MOST_DOTS * shape).toInt()).coerceAtLeast(1)
                Bitmap.createBitmap(wide, (wide / shape).roundToInt().coerceIn(1, GivenInside.MOST_DOTS / wide), Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.WHITE)
                    leaf.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }

        private fun openWords(file: ParcelFileDescriptor): Boolean = attempt { PageReader.of(file)?.also { words = it } } != null

        /** [at] is a part of the page, and [reach] a part of its width. */
        private fun address(page: Int, at: Offset, reach: Float): String? = words?.read(page) { leaf ->
            leaf.links().under(Offset(at.x * leaf.width, at.y * leaf.height), reach * leaf.width)?.text?.takeIf { WebAddress.of(it) != null }
        }

        private fun addresses(page: Int): List<String>? = words?.read(page) { leaf ->
            leaf.links().take(MOST_LINKS).map { it.text }.distinct().filter { WebAddress.of(it) != null }.take(PdfPages.MOST_ADDRESSES).toList()
        }

        /** The words, and four edges for each line of them. */
        private fun mark(page: Int, from: Offset, to: Offset): Pair<String, FloatArray>? = words?.read(page) { leaf ->
            val lines = if (from == to) emptyList() else leaf.lines()
            fun point(at: Offset) = Offset(at.x * leaf.width, at.y * leaf.height).let { lines.inItsLine(it) }.run { Point(x.roundToInt(), y.roundToInt()) }
            val ends = point(from) to point(to)
            // For Android one point is the wish for the word there.
            if (from != to && ends.first == ends.second) return@read null
            leaf.mark(ends.first, ends.second)?.let { (text, spots) ->
                text.cut(Marking.MOST_LETTERS) to spots.flatMap { listOf(it.left / leaf.width, it.top / leaf.height, it.right / leaf.width, it.bottom / leaf.height) }.toFloatArray()
            }
        }

        private fun <T> attempt(run: () -> T): T? = try { run() } catch (_: IOException) { null } catch (_: RuntimeException) { null } catch (_: OutOfMemoryError) { null }
    }

    internal companion object {
        const val OPEN = IBinder.FIRST_CALL_TRANSACTION
        const val DRAW = IBinder.FIRST_CALL_TRANSACTION + 1
        const val WORDS = IBinder.FIRST_CALL_TRANSACTION + 2
        const val OPEN_WORDS = IBinder.FIRST_CALL_TRANSACTION + 3
        const val ADDRESS = IBinder.FIRST_CALL_TRANSACTION + 4
        const val ADDRESSES = IBinder.FIRST_CALL_TRANSACTION + 5
        const val MARK = IBinder.FIRST_CALL_TRANSACTION + 6
    }
}

/** What stands on an open page and where, in points from its upper left corner. */
private class OpenLeaf(
    val width: Float, val height: Float, val words: () -> String, val links: () -> Sequence<LinkOnAPage>, val lines: () -> List<Rect>,
    val mark: (from: Point, to: Point) -> Pair<String, List<RectF>>?,
)

/**
 * Reads the words of a page, which Android can do since 15. A newer part of the system brings another reader to some phones with 12 to 14: that one
 * was never seen at work here, so they say that they cannot.
 */
@SuppressLint("NewApi")
private class PageReader private constructor(file: ParcelFileDescriptor) {
    private val reader = PdfRenderer(file)
    /** Of the page that was marked last: a finger that moves asks many times. */
    private var lines: Pair<Int, List<Rect>>? = null

    fun <T> read(page: Int, look: (OpenLeaf) -> T): T = reader.openPage(page).use { leaf ->
        val linesOfAll = { lines?.takeIf { it.first == page }?.second ?: linesOf(leaf.selectContent(SelectionBoundary(0), SelectionBoundary(Int.MAX_VALUE))).also { lines = page to it } }
        look(OpenLeaf(leaf.width.toFloat(), leaf.height.toFloat(), { textOf(leaf.textContents) }, { linksOf(leaf.linkContents) }, linesOfAll) { from, to ->
            markOf(leaf.selectContent(SelectionBoundary(from), SelectionBoundary(to)))
        })
    }

    companion object {
        val isHere: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
        fun of(file: ParcelFileDescriptor): PageReader? = if (isHere) PageReader(file) else null
    }
}

@SuppressLint("NewApi")
private fun textOf(parts: List<PdfPageTextContent>) = parts.joinToString("\n") { it.text }

@SuppressLint("NewApi")
private fun linksOf(links: List<PdfPageLinkContent>) = links.asSequence().map { link ->
    LinkOnAPage(link.uri.toString(), link.bounds.take(MOST_LINES_OF_A_LINK).map { upright(it.left, it.top, it.right, it.bottom) })
}

@SuppressLint("NewApi")
private fun markOf(marked: PageSelection?): Pair<String, List<RectF>>? = marked?.selectedTextContents?.let { parts -> textOf(parts) to parts.flatMap { it.bounds }.take(Marking.MOST_SPOTS) }

@SuppressLint("NewApi")
private fun linesOf(all: PageSelection?): List<Rect> =
    all?.selectedTextContents.orEmpty().asSequence().flatMap { it.bounds }.map { upright(it.left, it.top, it.right, it.bottom) }.asLines()

/** The pages of one PDF, as the app sees them: asked for one after the other in [PdfReader]. */
internal class PdfPages(private val reader: ReaderProcess, all: Int, private val texts: PdfWords) :
    GivenInside.Leaves(minOf(all, MOST_PAGES), isPicture = false, all) {
    private val turn = Mutex()
    @Volatile private var isClosed = false

    override suspend fun draw(page: Int, width: Int): Bitmap? = withContext(Dispatchers.IO) {
        turn.withLock {
            if (isClosed) return@withLock null
            picture(page, width)
        }?.also { shapes[page] = it.width.toFloat() / it.height }
    }

    /**
     * The reader draws into memory that this process has made, and says how large the picture is. A file may have taken it over, so the size is
     * looked at before there is a picture: no larger than what was asked for, and no larger than the memory.
     */
    private fun picture(page: Int, width: Int): Bitmap? = try {
        // Only what is written to takes room.
        SharedMemory.create(null, GivenInside.MOST_DOTS * DOT).use { room ->
            val (wide, high) = reader.askOrNull(PdfReader.DRAW, { writeInt(page); writeInt(width); room.writeToParcel(this, 0) }) { readInt() to readInt() } ?: return null
            if (wide !in 1..width || high < 1 || wide.toLong() * high > GivenInside.MOST_DOTS) return null
            val dots = room.mapReadOnly()
            try {
                dots.limit(wide * high * DOT)
                Bitmap.createBitmap(wide, high, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(dots) }
            } finally { SharedMemory.unmap(dots) }
        }
    } catch (_: ErrnoException) { null } catch (_: OutOfMemoryError) { null }

    override val reading: GivenInside.Reading get() = texts.reading

    override suspend fun words(page: Int): String? = texts.ask(PdfReader.WORDS, { writeInt(page) }) { readString() }
        // They are words of a file: nothing hidden in them reaches the ear.
        ?.let { TalkText.clean(it.replace("\r\n", "\n")).trim() }?.takeIf { it.isNotEmpty() }

    // Only what this process finds to be the address of a page is one, whatever the reader says.
    override suspend fun address(page: Int, at: Offset, reach: Float): WebAddress? =
        texts.ask(PdfReader.ADDRESS, { writeInt(page); writeFloat(at.x); writeFloat(at.y); writeFloat(reach) }) { readString() }?.let(WebAddress::of)

    override suspend fun addresses(page: Int): List<WebAddress> =
        texts.ask(PdfReader.ADDRESSES, { writeInt(page) }) { List(readInt().coerceIn(0, MOST_ADDRESSES)) { readString() } }
            // No list is made as long as somebody else says.
            .orEmpty().mapNotNull { it?.let(WebAddress::of) }.distinct()

    override suspend fun mark(wish: MarkingWish): Marking? =
        texts.ask(PdfReader.MARK, { writeInt(wish.page); writeFloat(wish.from.x); writeFloat(wish.from.y); writeFloat(wish.to.x); writeFloat(wish.to.y) }) { readString() to createFloatArray() }
            ?.let { (text, edges) -> Marking.of(wish.page, text, edges) }

    /** At once, also while a page is being drawn: its process ends, and the page is none. */
    override fun close() {
        if (isClosed) return
        isClosed = true
        reader.close()
        texts.close()
    }

    companion object {
        /** More pages than these are not drawn here. */
        const val MOST_PAGES = 200
        /** The bytes of one. */
        private const val DOT = 4
        /** For whoever hears the page. Compose ends the app at 32 actions on one element. */
        const val MOST_ADDRESSES = 20

        /** Null: nothing that can be shown. [open] gives the file as often as it is asked, each time one that belongs to this. */
        suspend fun of(context: Context, open: () -> ParcelFileDescriptor): PdfPages? = open().use { file ->
            var pages: PdfPages? = null
            val reader = ReaderProcess.start(context.applicationContext) ?: return@use null
            try {
                val all = withContext(Dispatchers.IO) { reader.askOrNull(PdfReader.OPEN, { file.writeToParcel(this, 0) }) { readInt() } } ?: 0
                if (all > 0) pages = PdfPages(reader, all, PdfWords(open) { ReaderProcess.start(context.applicationContext) })
                pages
            } finally { if (pages == null) reader.close() }
        }
    }
}

/** The words of the same file. Their process begins with the first question, and for most files nobody asks one. */
internal class PdfWords(
    private val open: () -> ParcelFileDescriptor, isHere: Boolean = PageReader.isHere, private val patienceMs: Long = 5_000, private val start: suspend () -> ReaderProcess?,
) {
    private val turn = Mutex()
    private var reader: ReaderProcess? = null
    private var isClosed = false
    @Volatile var reading = if (isHere) GivenInside.Reading.HERE else GivenInside.Reading.NOT_ON_THIS_PHONE; private set

    /**
     * Null: nothing there, or nobody who could tell. One that is taken back keeps its turn until it is answered: the reader is busy with it all
     * the same, and the next one would lose its time behind it.
     */
    suspend fun <T> ask(code: Int, write: Parcel.() -> Unit, read: Parcel.() -> T): T? = turn.withLock { withContext(NonCancellable) { asked(code, write, read) } }

    private suspend fun <T> asked(code: Int, write: Parcel.() -> Unit, read: Parcel.() -> T): T? {
        if (reading != GivenInside.Reading.HERE || isClosed) return null
        val one = reader ?: begin()
        val came = one?.waitedFor(patienceMs, code, write, read)
        // It hangs or is gone, and it would be the same with the next question.
        if (came == null || came.isFailure) giveUp()
        return came?.getOrNull()
    }

    private suspend fun begin(): ReaderProcess? {
        if (lost.get() >= MOST_LOST) return null
        val one = start() ?: return null
        var isReady = false
        try {
            // The file is looked through before the first question, and a large one may take its time.
            // And it is written once more for it: whoever asks may be the glass.
            isReady = withContext(Dispatchers.IO) {
                open().use { file -> one.waitedFor(2 * patienceMs, PdfReader.OPEN_WORDS, { file.writeToParcel(this, 0) }) { readInt() } }?.getOrNull() == 1 && keep(one)
            }
        } catch (_: IOException) {} finally { if (!isReady) one.close() }
        return one.takeIf { isReady }
    }

    /** False: the person has left meanwhile. */
    @Synchronized private fun keep(one: ReaderProcess): Boolean { if (!isClosed) reader = one; return !isClosed }

    private fun giveUp() { reading = GivenInside.Reading.NOT_IN_THIS_FILE; close() }

    @Synchronized fun close() {
        isClosed = true
        reader?.close()
        reader = null
    }

    companion object {
        /** A call to another process hears no end of waiting, so nobody waits in it: it has a place of its own, and is left alone there. Null: no answer in this time. */
        private suspend fun <T> ReaderProcess.waitedFor(ms: Long, code: Int, write: Parcel.() -> Unit, read: Parcel.() -> T): Result<T>? {
            val answer = CompletableDeferred<Result<T>>()
            // Written here: what it is made of may be closed by the time that the other thread begins.
            val data = Parcel.obtain().also(write)
            lost.incrementAndGet()
            calls.launch { try { answer.complete(runCatching { ask(code, data, read) }) } finally { lost.decrementAndGet() } }
            return withTimeoutOrNull(ms) { answer.await() }
        }

        private val calls = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        /** Calls that have not come back. A reader that was taken over does not end when it is told to, and each one keeps a thread of the app. With [MOST_LOST] of them no further file gets words, and it says so as if it were the fault of that file. */
        internal val lost = AtomicInteger()
        internal const val MOST_LOST = 4
    }
}

/** One process of [PdfReader], with one file. */
internal class ReaderProcess(private val binder: IBinder, private val end: () -> Unit) {
    private var isClosed = false

    /** It ends, whatever it is doing. */
    @Synchronized fun close() {
        if (isClosed) return
        isClosed = true
        end()
    }

    /** Null: the process is gone. */
    fun <T> askOrNull(code: Int, write: Parcel.() -> Unit, read: Parcel.() -> T): T? =
        try { ask(code, Parcel.obtain().also(write), read) } catch (_: RemoteException) { null } catch (_: RuntimeException) { null } catch (_: OutOfMemoryError) { null }

    /** [data] is used up. */
    @Throws(RemoteException::class)
    fun <T> ask(code: Int, data: Parcel, read: Parcel.() -> T): T {
        val reply = Parcel.obtain()
        try {
            if (!binder.transact(code, data, reply, 0)) throw RemoteException()
            return reply.read()
        } finally { data.recycle(); reply.recycle() }
    }

    /** The way to it. */
    private class Line : ServiceConnection {
        val reader = CompletableDeferred<IBinder?>()
        override fun onServiceConnected(name: ComponentName, service: IBinder) { reader.complete(service) }
        override fun onServiceDisconnected(name: ComponentName) { reader.complete(null) }
        override fun onBindingDied(name: ComponentName) { reader.complete(null) }
        override fun onNullBinding(name: ComponentName) { reader.complete(null) }
    }

    companion object {
        private const val START_MS = 10_000L

        /** Null: it did not come. */
        suspend fun start(app: Context): ReaderProcess? {
            val line = Line()
            var process: ReaderProcess? = null
            // Each file has processes of its own: the one before it may just be ending.
            val name = "pdf_" + UUID.randomUUID().toString().replace("-", "")
            try {
                if (!app.bindIsolatedService(Intent(app, PdfReader::class.java), Context.BIND_AUTO_CREATE, name, Executor { it.run() }, line)) return null
                process = withTimeoutOrNull(START_MS) { line.reader.await() }?.let { binder -> ReaderProcess(binder) { app.unbindService(line) } }
                return process
            } finally { if (process == null) app.unbindService(line) }
        }
    }
}
