package io.github.umitkacar.kovanz

import android.app.Application
import java.io.File
import java.io.IOException

/** All that this app keeps on the phone and in which these words stand, also when they stand only in the name of a file or a folder. */
internal fun Application.filesThatHold(words: String): List<String> = dataDir.walk().filter { file ->
    words in file.relativeTo(dataDir).path || file.isFile && words in read(file)
}.map { it.relativeTo(dataDir).path }.toList()

/** One that is replaced or taken away meanwhile holds nothing any more. Any other that cannot be read is no file without the words. */
private fun read(file: File): String = try { file.readText() } catch (e: IOException) { if (file.exists()) throw e else "" }
