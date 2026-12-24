package io.github.umitkacar.kovanz.talk

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.GivenFile
import java.io.File
import java.io.IOException
import java.util.UUID

/** Hands out what [GivenFolder] holds, one file at a time, and only to the app that the person has chosen. */
class GivenProvider : FileProvider()

/**
 * The one place where a file of hers lies on the disk of the phone, in the part that belongs to this app alone and that no backup
 * takes along. Something lies there only after the person wanted to share it. The other app may still read it when the page is closed, so it goes
 * with the next one that is shared, with its computer, at the next start of the app, or when the app comes to the front after an hour.
 */
class GivenFolder(private val folder: File) {
    constructor(context: Context) : this(File(context.cacheDir, NAME))

    /** What a sudden end of the app has left goes with the next start. */
    fun clear() { folder.deleteRecursively() }

    /** What has lain there for an hour goes. So does what says that it comes from later than now. */
    fun clearOld(nowMs: Long = System.currentTimeMillis()) {
        folder.listFiles().orEmpty().filter { lies -> (lies.listFiles()?.firstOrNull() ?: lies).lastModified().let { it > nowMs || nowMs - it > HOUR_MS } }.forEach { it.deleteRecursively() }
    }

    /** Null: the phone could not keep it. */
    fun keep(file: GivenFile, bytes: ByteArray): File? {
        clear()
        val place = File(File(folder, UUID.randomUUID().toString()), file.nameOnDisk)
        return try {
            if (!place.parentFile!!.mkdirs()) throw IOException()
            place.also { it.writeBytes(bytes) }
        } catch (_: IOException) { clear(); null }
    }

    /** For a reader that wants a place on the disk. It has no name there any more when this comes back, and goes with the reader. */
    @Throws(IOException::class)
    fun unnamed(bytes: ByteArray): ParcelFileDescriptor {
        folder.mkdirs()
        val place = File.createTempFile("page", null, folder)
        try {
            place.writeBytes(bytes)
            return ParcelFileDescriptor.open(place, ParcelFileDescriptor.MODE_READ_ONLY)
        } finally { place.delete() }
    }

    companion object {
        /** The same name as in res/xml/given.xml. */
        internal const val NAME = "given"
        private const val HOUR_MS = 3_600_000L

        fun mediaType(kind: FileKind) = when (kind) {
            FileKind.PDF -> "application/pdf"
            FileKind.PNG -> "image/png"
            FileKind.JPEG -> "image/jpeg"
            else -> "text/plain"
        }

        /** The phone's own page: here a person keeps the file or passes it on. The app does neither. */
        fun share(context: Context, place: File, kind: FileKind): Intent {
            val uri: Uri = FileProvider.getUriForFile(context, context.packageName + ".given", place)
            val send = Intent(Intent.ACTION_SEND).setType(mediaType(kind)).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // The right to read it goes along with this.
            send.clipData = ClipData.newRawUri(null, uri)
            return Intent.createChooser(send, null)
        }
    }
}
