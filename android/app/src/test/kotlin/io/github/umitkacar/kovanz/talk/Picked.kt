package io.github.umitkacar.kovanz.talk

import kotlinx.coroutines.CompletableDeferred

/** A file that the person of a test has chosen. [held]: the app that has it takes its time. Without [bytes] it cannot be read. */
internal class Picked(private val name: String, private val bytes: ByteArray? = name.toByteArray(), private val isPhoto: Boolean = false, private val held: CompletableDeferred<Unit>? = null) : ChosenFile {
    var reads = 0
        private set
    override val known = if (isPhoto) FileBasket.About(name, true) else null
    override suspend fun look() = FileBasket.About(name, isPhoto)
    override suspend fun read(about: FileBasket.About): ByteArray? { reads++; held?.await(); return bytes }
}

/** One file beside my words to her, chosen and read at once. */
internal suspend fun TalkRoom.attach(chosen: ByteArray, name: String, isPhoto: Boolean) {
    val ids = basket.expect(listOf(FileBasket.About(name, isPhoto)))
    basket.settle(ids, mostFiles)
    basket.attach(chosen, ids.single(), isPhoto)
}
