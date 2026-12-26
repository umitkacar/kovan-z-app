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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.share.OfAnotherApp
import io.github.umitkacar.kovanz.share.Pasted
import io.github.umitkacar.kovanz.share.Shared
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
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
class FileChoice internal constructor(val photos: () -> Unit, val documents: () -> Unit, /** What was pasted or dropped, and what carries the right to read it. */ internal val takes: (Pasted, held: Any) -> Unit = { _, _ -> })

/**
 * The system shows its own page for the photos and for the documents, and the app gets only what the person picks: it has no right to
 * the storage and asks for none. What is picked goes to its [place]. [places]: so many may still go along; the page of the documents knows
 * no limit. [scope] has to live longer than the page when a door can take the page away.
 */
@Composable
fun rememberFileChoice(place: FilePlace, places: Int, scope: CoroutineScope = rememberCoroutineScope()): FileChoice {
    val resolver = LocalContext.current.contentResolver
    // The phone never knows the real name of a photo, so nobody is told one.
    val photo = FileBasket.About(stringResource(R.string.file_photo) + ".jpg", isPhoto = true)
    fun bring(chosen: List<Uri>, known: FileBasket.About?) {
        // In this very step and not a moment later: nobody may send the words without what was just chosen.
        if (chosen.isNotEmpty()) scope.launch(start = CoroutineStart.UNDISPATCHED) { place.bring(chosen.map { OfThePhone(resolver, it, known, photo) }) }
    }
    val single = rememberLauncherForActivityResult(PickVisualMedia()) { bring(listOfNotNull(it), photo) }
    val several = rememberLauncherForActivityResult(PickMultipleVisualMedia(places.coerceAtLeast(2))) { bring(it, photo) }
    val documents = rememberLauncherForActivityResult(OpenMultipleDocuments()) { bring(it, null) }
    val pictures = PickVisualMediaRequest(PickVisualMedia.ImageOnly)
    fun takes(pasted: Pasted, held: Any) {
        if (pasted.refused > 0) place.isUnread = true
        val files = pasted.files.take(Shared.MOST).map { OfAnotherApp(resolver, it, photo.name, { place.basket.limits }, held) }
        if (files.isNotEmpty()) scope.launch(start = CoroutineStart.UNDISPATCHED) { place.bring(files, pasted.files.size - files.size) }
    }
    return FileChoice({ if (places > 1) several.launch(pictures) else single.launch(pictures) }, { documents.launch(arrayOf("application/pdf", "text/*", "application/json", "application/xml", "image/*")) }, ::takes)
}

/** [photo]: what every picture is called, also one out of the files. Its own name can say when it was taken. */
private class OfThePhone(private val resolver: ContentResolver, private val file: Uri, override val known: FileBasket.About?, private val photo: FileBasket.About) : ChosenFile {
    override suspend fun look() = withContext(Dispatchers.IO) { if (resolver.isPicture(file)) photo else FileBasket.About(resolver.nameOf(file), isPhoto = false) }
    override suspend fun read(about: FileBasket.About) = withContext(Dispatchers.IO) { resolver.read(file) }
}

/** The app that has the file answers here, and any error of it comes out of these calls: then the file cannot be read, and no more. */
private fun <T> asked(answer: () -> T?): T? = try { answer() } catch (_: IOException) { null } catch (_: RuntimeException) { null } catch (_: OutOfMemoryError) { null }

internal fun ContentResolver.read(file: Uri, most: Int = LARGEST_READ): ByteArray? = asked { openInputStream(file)?.use { it.readAtMost(most) } }

/** As the app says that has it. The bytes decide what it is. */
internal fun ContentResolver.isPicture(file: Uri): Boolean = asked { getType(file) }?.startsWith("image/") == true

internal fun ContentResolver.nameOf(file: Uri): String =
    asked { query(file, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } } ?: file.lastPathSegment.orEmpty()
