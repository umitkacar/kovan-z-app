package io.github.umitkacar.kovanz.terminal

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs

/** Where the glass stands over the picture, how large the letters are, and what is marked. Nothing of it leaves the phone. */
class GlassState(letters: Float = TerminalLayout.LETTER) {
    /** The size that the person chose for the upright phone. */
    var letters by mutableFloatStateOf(letters.coerceIn(TerminalLayout.LETTERS))
        private set
    var offset by mutableStateOf(Dots.ZERO)
        private set
    var marked by mutableStateOf<Marked?>(null)
        private set
    /** The finger moved the picture: it stays there until the person types or comes back to the beginning of the last lines. */
    var isHeld by mutableStateOf(false)
        private set
    /** The newest touch on Copy, as long as its text is not in the clipboard. */
    private var copy by mutableStateOf<Any?>(null)
    val isCopying get() = copy != null
    private var layout: TerminalLayout? = null
    private val wheel = Wheel()

    /** The picture, the letters or the glass have changed. */
    fun lay(new: TerminalLayout, cursor: Cursor?) {
        val old = layout
        layout = new
        if (old != null && (old.columns != new.columns || old.rows != new.rows)) marked = null
        // Larger letters grow out of the middle of the glass.
        val here = if (old == null || old.cell == new.cell) offset else Dots(
            (offset.x + old.visible.x / 2) * new.cell.x / old.cell.x - new.visible.x / 2, (offset.y + old.visible.y / 2) * new.cell.y / old.cell.y - new.visible.y / 2)
        offset = new.within(if (isHeld || marked != null || cursor == null) here else new.showing(cursor, here))
    }

    fun beginCopy(): Any = Any().also { copy = it }

    /** Whether [one] is still the newest. An older one, whose answer comes behind it, leaves the clipboard alone. */
    fun endCopy(one: Any): Boolean = (copy === one).also { if (it) copy = null }

    fun beginDrag() { wheel.begin(); isHeld = true }

    /** The finger went [by] dots. Returns the steps of the wheel for what the glass did not take: positive ones lead to older lines. */
    fun drag(by: Dots): Int {
        val layout = layout ?: return 0
        val was = offset
        offset = layout.within(Dots(was.x - by.x, was.y - by.y))
        val left = by.y - (was.y - offset.y)
        // The finger that marks text turns no wheel.
        return if (marked != null || abs(left) < 0.01f) 0 else wheel.move(left, layout.cell.y)
    }

    /** A glass further back (1) or on (-1), for whoever has no finger on it. Returns the steps of the wheel, as [drag] does. */
    fun turnPage(way: Int): Int {
        val layout = layout ?: return 0
        beginDrag()
        // Two lines stay, so that the ear finds the place again.
        return drag(Dots(0f, way * maxOf(layout.cell.y, layout.visible.y - 2 * layout.cell.y))).also { endDrag() }
    }

    /** The picture goes on by itself after the finger has left. It turns no wheel. */
    fun glide(by: Dots) { layout?.let { offset = it.within(Dots(offset.x - by.x, offset.y - by.y)) } }

    /** Back at the end: the picture may follow the cursor again. */
    fun endDrag() {
        val layout = layout ?: return
        val end = layout.within(Dots(0f, Float.MAX_VALUE))
        isHeld = offset.x > 0f || offset.y < end.y - 1f
    }

    /** By two fingers, or by an action for whoever has none for it. */
    fun grow(by: Float) {
        letters = (letters * by).coerceIn(TerminalLayout.LETTERS)
        isHeld = true
    }

    /** A key was pressed: the person looks at the cursor again. */
    fun follow(cursor: Cursor?) {
        isHeld = false
        marked = null
        val layout = layout ?: return
        if (cursor != null) offset = layout.showing(cursor, offset)
    }

    fun place(point: Dots) = layout?.place(point, offset)

    /** Marks the word under a finger. */
    fun mark(point: Dots, glass: Glass) {
        val place = place(point) ?: return
        val word = Marked.word(glass.rows.getOrElse(place.row) { emptyList() }, place.column)
        marked = Marked.of(TextPlace(place.row, word.first), TextPlace(place.row, word.last))
    }

    /** The finger is still down after the long press: it takes more with it. */
    fun extend(point: Dots) {
        val now = marked ?: return
        val place = place(point) ?: return
        if (place < now.first) marked = Marked.of(place, now.last) else if (place > now.last) marked = Marked.of(now.first, place)
    }

    /** Returns the end that the finger holds now. */
    fun move(end: Marked.End, point: Dots): Marked.End {
        val now = marked ?: return end
        val (new, held) = now.moved(end, place(point) ?: return end)
        marked = new
        return held
    }

    /** Where a handle hangs on the glass: under the letter, before the first one or behind the last one. */
    fun foot(end: Marked.End): Dots? {
        val now = marked ?: return null
        val layout = layout ?: return null
        val place = if (end == Marked.End.FIRST) now.first else now.last
        return Dots((place.column + if (end == Marked.End.LAST) 1 else 0) * layout.cell.x - offset.x, (place.row + 1) * layout.cell.y - offset.y)
    }

    fun unmark() { marked = null }
}
