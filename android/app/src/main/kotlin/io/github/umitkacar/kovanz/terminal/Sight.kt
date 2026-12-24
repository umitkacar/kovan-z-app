package io.github.umitkacar.kovanz.terminal

/**
 * Whether what stands on the glass is the picture of now. A key answers what the person sees, so it waits for that.
 *
 * The computer says when the present picture is complete, once for each look, and nothing else counts: other bytes can be an old
 * picture that is painted anew for another size. The first look is the opening.
 */
internal class Sight {
    private var isSeen = true
    private var drawn = 0L
    /** Looks that the computer has not answered yet. It answers each one, in their order. */
    private var unanswered = 0
    /** So much has to be drawn until the picture is the one of now. Null: nobody has looked yet, or nobody knows. */
    private var end: Long? = null
    /** Her window is getting another size, and her program paints itself anew. */
    private var isChanging = false

    val isFresh: Boolean get() = isSeen && !isChanging && unanswered == 0 && end.let { it != null && drawn >= it }

    fun look(seen: Boolean) {
        isSeen = seen
        if (seen) {
            unanswered++
            end = null
        }
    }

    fun present(bytes: Long) {
        if (unanswered > 0 && --unanswered == 0) end = maxOf(1, bytes)
    }

    fun changes() { isChanging = true }

    /** [paintsAnew]: the window has another size now, so new bytes are on their way. */
    fun changed(paintsAnew: Boolean) {
        if (!isChanging) return
        isChanging = false
        if (paintsAnew) end = end?.let { maxOf(it, drawn + 1) }
    }

    fun drew(until: Long) { drawn = until }
}
