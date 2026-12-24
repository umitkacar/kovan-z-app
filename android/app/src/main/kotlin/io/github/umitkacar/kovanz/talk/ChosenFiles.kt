package io.github.umitkacar.kovanz.talk

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.umitkacar.kovanz.R
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Nothing larger is even read: no computer takes it, and a phone has little memory. A photo gets smaller later. */
internal const val LARGEST_READ = 60_000_000

/** Null: more than [most] bytes. It stops there and does not read on. */
internal fun InputStream.readAtMost(most: Int): ByteArray? {
    val out = ByteArrayOutputStream()
    val piece = ByteArray(64 * 1024)
    while (true) {
        val n = read(piece)
        if (n < 0) return out.toByteArray()
        if (out.size() + n > most) return null
        out.write(piece, 0, n)
    }
}

/** The two ways to choose something. */
class FileChoice internal constructor(val photos: () -> Unit, val documents: () -> Unit)

/**
 * The system shows its own page for the photos and for the documents, and the app gets only what the person picks: it has no right to
 * the storage and asks for none. [places]: so many may still go along. [take] gets the bytes, a name, and whether it is a photo;
 * [ready] waits until files can go and says how many: Android may have ended the app meanwhile. [scope] has to live longer than the page when a door can take the page away. [unread] is told when something could not be read, and [leftOut] how many had no place any more: the page for documents knows no limit.
 */
@Composable
fun rememberFileChoice(places: Int, scope: CoroutineScope = rememberCoroutineScope(), ready: suspend () -> Int = { places }, take: suspend (bytes: ByteArray, name: String, isPhoto: Boolean) -> Unit, unread: () -> Unit, leftOut: (Int) -> Unit): FileChoice {
    val resolver = LocalContext.current.contentResolver
    // The phone never knows the real name of a photo, so nobody is told one.
    val photo = stringResource(R.string.file_photo) + ".jpg"
    val takes by rememberUpdatedState(take)
    val fails by rememberUpdatedState(unread)
    val tooMany by rememberUpdatedState(leftOut)
    val waits by rememberUpdatedState(ready)
    fun read(chosen: List<Uri>, isPhoto: Boolean) {
        if (chosen.isNotEmpty()) scope.launch {
            val most = waits()
            // Before the first one goes: afterwards there are fewer places.
            val go = chosen.take(most)
            if (chosen.size > go.size) tooMany(chosen.size - go.size)
            for (one in go) {
                val bytes = withContext(Dispatchers.IO) { resolver.read(one) }
                if (bytes == null) fails() else takes(bytes, if (isPhoto) photo else withContext(Dispatchers.IO) { resolver.nameOf(one) }, isPhoto)
            }
        }
    }
    val single = rememberLauncherForActivityResult(PickVisualMedia()) { read(listOfNotNull(it), isPhoto = true) }
    val several = rememberLauncherForActivityResult(PickMultipleVisualMedia(places.coerceAtLeast(2))) { read(it, isPhoto = true) }
    val documents = rememberLauncherForActivityResult(OpenMultipleDocuments()) { read(it, isPhoto = false) }
    val pictures = PickVisualMediaRequest(PickVisualMedia.ImageOnly)
    return FileChoice({ if (places > 1) several.launch(pictures) else single.launch(pictures) }, { documents.launch(arrayOf("application/pdf", "text/*", "application/json", "application/xml")) })
}

private fun ContentResolver.read(file: Uri): ByteArray? = try { openInputStream(file)?.use { it.readAtMost(LARGEST_READ) } } catch (_: IOException) { null } catch (_: SecurityException) { null } catch (_: OutOfMemoryError) { null }

private fun ContentResolver.nameOf(file: Uri): String = try {
    query(file, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
} catch (_: SecurityException) { null } ?: file.lastPathSegment.orEmpty()
