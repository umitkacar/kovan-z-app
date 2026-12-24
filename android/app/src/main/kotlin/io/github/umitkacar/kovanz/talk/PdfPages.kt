package io.github.umitkacar.kovanz.talk

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.RemoteException
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executor
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Draws the pages of one PDF in a process of its own that has no right of the app: no files, no net, no key. What a file does to the
 * reader of the phone ends there: the app hears that the page cannot be drawn. It gets one open file and gives back pictures.
 */
class PdfReader : Service() {
    override fun onBind(intent: Intent): IBinder = Pages()

    /** A page that is still being drawn, or never ends, goes along. */
    override fun onDestroy() = Process.killProcess(Process.myPid())

    private class Pages : Binder() {
        private var reader: PdfRenderer? = null

        /** The phone's reader holds one page open at a time. */
        @Synchronized
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (reply == null) return false
            when (code) {
                OPEN -> reply.writeInt(open(ParcelFileDescriptor.CREATOR.createFromParcel(data)))
                DRAW -> {
                    val picture = draw(data.readInt(), data.readInt())
                    reply.writeInt(if (picture == null) 0 else 1)
                    picture?.writeToParcel(reply, 0)
                    picture?.recycle()
                }
                else -> return super.onTransact(code, data, reply, flags)
            }
            return true
        }

        /** How many pages. 0: none that can be read, or one that wants a password. Nobody is asked for it. */
        private fun open(file: ParcelFileDescriptor): Int = attempt { PdfRenderer(file).also { reader = it }.pageCount } ?: 0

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

        private fun <T> attempt(run: () -> T): T? = try { run() } catch (_: IOException) { null } catch (_: RuntimeException) { null } catch (_: OutOfMemoryError) { null }
    }

    internal companion object {
        const val OPEN = IBinder.FIRST_CALL_TRANSACTION
        const val DRAW = IBinder.FIRST_CALL_TRANSACTION + 1
    }
}

/** The pages of one PDF, as the app sees them: asked for one after the other in [PdfReader]. */
internal class PdfPages private constructor(private val context: Context, private val line: Line, private val reader: IBinder, all: Int) :
    GivenInside.Leaves(minOf(all, MOST_PAGES), isPicture = false, all) {
    private val turn = Mutex()
    @Volatile private var isClosed = false

    override suspend fun draw(page: Int, width: Int): Bitmap? = withContext(Dispatchers.IO) {
        turn.withLock {
            if (isClosed) return@withLock null
            reader.ask(PdfReader.DRAW, { writeInt(page); writeInt(width) }) { if (readInt() == 0) null else Bitmap.CREATOR.createFromParcel(this) }
        }?.also { shapes[page] = it.width.toFloat() / it.height }
    }

    /** At once, also while a page is being drawn: its process ends, and the page is none. */
    override fun close() {
        if (isClosed) return
        isClosed = true
        context.unbindService(line)
    }

    /** The way to the process of the reader. */
    private class Line : ServiceConnection {
        val reader = CompletableDeferred<IBinder?>()
        override fun onServiceConnected(name: ComponentName, service: IBinder) { reader.complete(service) }
        override fun onServiceDisconnected(name: ComponentName) { reader.complete(null) }
        override fun onBindingDied(name: ComponentName) { reader.complete(null) }
        override fun onNullBinding(name: ComponentName) { reader.complete(null) }
    }

    companion object {
        /** More pages than these are not drawn here. */
        const val MOST_PAGES = 200
        private const val START_MS = 10_000L

        /** Null: nothing that can be shown. [file] belongs to this from now on. */
        suspend fun of(context: Context, file: ParcelFileDescriptor): PdfPages? = file.use {
            val app = context.applicationContext
            val line = Line()
            var pages: PdfPages? = null
            // Each file has a process of its own: the one before it may just be ending.
            val name = "pdf_" + UUID.randomUUID().toString().replace("-", "")
            try {
                if (!app.bindIsolatedService(Intent(app, PdfReader::class.java), Context.BIND_AUTO_CREATE, name, Executor { it.run() }, line)) return@use null
                val reader = withTimeoutOrNull(START_MS) { line.reader.await() } ?: return@use null
                val all = withContext(Dispatchers.IO) { reader.ask(PdfReader.OPEN, { file.writeToParcel(this, 0) }) { readInt() } } ?: 0
                if (all > 0) pages = PdfPages(app, line, reader, all)
                pages
            } finally { if (pages == null) app.unbindService(line) }
        }

        /** Null: the process of the reader is gone. */
        private fun <T> IBinder.ask(code: Int, write: Parcel.() -> Unit, read: Parcel.() -> T): T? {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try { data.write(); if (transact(code, data, reply, 0)) reply.read() else null }
            catch (_: RemoteException) { null } catch (_: RuntimeException) { null }
            finally { data.recycle(); reply.recycle() }
        }
    }
}
