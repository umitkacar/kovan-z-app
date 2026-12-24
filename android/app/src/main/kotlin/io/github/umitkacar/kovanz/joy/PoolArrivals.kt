package io.github.umitkacar.kovanz.joy

/**
 * Brings two words together that come from two threads in either order: which file a number of the SoundPool belongs to, and
 * whether that number was read. [arrived] is called once for each file, on the thread of the later word. Both words come to the
 * main thread.
 */
internal class PoolArrivals(private val arrived: (file: String, id: Int, isRead: Boolean) -> Unit) {
    private val named = mutableMapOf<Int, String>()
    /** Read before anybody knew its name: the reading begins at once, and a short file is quick. */
    private val early = mutableMapOf<Int, Boolean>()

    fun named(id: Int, file: String) {
        val isRead = early.remove(id)
        if (isRead == null) named[id] = file else arrived(file, id, isRead)
    }

    fun read(id: Int, isRead: Boolean) {
        val file = named.remove(id)
        if (file == null) early[id] = isRead else arrived(file, id, isRead)
    }
}
