package io.github.umitkacar.kovanz.talk

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.umitkacar.kovanz.contract.TalkText
import kotlin.math.abs
import kotlin.math.hypot

/** Words of one page that the person has marked. [spots]: where they stand, a line for each, as parts of the page from 0 to 1. */
internal class Marking(val page: Int, val text: String, val spots: List<Rect>) {
    val first: Offset get() = spots.first().centerLeft
    val last: Offset get() = spots.last().centerRight

    companion object {
        const val MOST_LETTERS = 50_000
        const val MOST_SPOTS = 500
        private val PAGE = Rect(0f, 0f, 1f, 1f)

        /** From what the reader has given back, which may be anything: the file may have taken the reader over. Null: nothing is marked. */
        fun of(page: Int, text: String?, edges: FloatArray?): Marking? {
            val words = TalkText.clean(text.orEmpty().cut(MOST_LETTERS).replace("\r\n", "\n")).trim().ifEmpty { return null }
            val spots = ArrayList<Rect>()
            if (edges == null) return null
            for (at in 0..edges.size - 4 step 4) {
                if (spots.size == MOST_SPOTS) break
                if ((at until at + 4).any { !edges[it].isFinite() }) continue
                val spot = upright(edges[at], edges[at + 1], edges[at + 2], edges[at + 3]).intersect(PAGE)
                if (spot.left < spot.right && spot.top < spot.bottom) spots += spot
            }
            return if (spots.isEmpty()) null else Marking(page, words, spots)
        }
    }
}

/**
 * What is copied, as one can see it on a few lines. A row of empty lines or of blanks would push a command out of sight, so each row of them is one
 * sign, and the end is always there. Only for the eye and the ear: what is copied stays as it is.
 */
internal fun onOnePlate(text: String): String {
    val seen = NOTHING_TO_SEE.replace(text) { if ('\n' in it.value) " ↵ " else if (it.value.length > 1) " ␣ " else " " }
    return if (seen.length <= PLATE + END_OF_PLATE) seen else seen.cut(PLATE) + "…" + seen.takeLast(END_OF_PLATE).dropWhile { it.isLowSurrogate() }
}

/** Blanks of every kind, and letters that are drawn as nothing. */
private val NOTHING_TO_SEE = Regex("[\\s\\p{Z}\u115F\u1160\u2800\u3164\uFFA0]+")
private const val PLATE = 300
internal const val END_OF_PLATE = 40

/** What the person wants to be marked: from one point of a page to another. The same point twice is the word there. */
internal class MarkingWish(val page: Int, val from: Offset, val to: Offset) {
    val isOneWord: Boolean get() = from == to

    companion object {
        /** One end stays at [fixed], in a line that is [line] high, and the finger is at [moved]. The reader gets them as one reads. */
        fun between(page: Int, fixed: Offset, line: Float, moved: Offset): MarkingWish {
            val down = moved.y - fixed.y
            val isBefore = if (abs(down) > line * 0.7f) down < 0 else moved.x < fixed.x
            return if (isBefore) MarkingWish(page, moved, fixed) else MarkingWish(page, fixed, moved)
        }
    }
}

/**
 * Where a [finger] is meant to be that pulls one end of a mark, among the lines of a page. Android takes the letter that is nearest in a
 * straight line, and right of a short last line that is one of the line above. A person means the line that the finger has reached, up to
 * its end: also below the last one, and never the other column. Lines that run from top to bottom are left to Android.
 */
internal fun List<Rect>.inItsLine(finger: Offset): Offset {
    if (sumOf { (it.width - it.height).toDouble() } <= 0) return finger
    fun Rect.beside() = maxOf(left - finger.x, 0f, finger.x - right)
    val nearest = minBy { hypot(it.beside(), maxOf(it.top - finger.y, 0f, finger.y - it.bottom)) }
    // A heading over two columns touches both. What stands over or under the finger says which of them is meant.
    val here = filter { finger.x in it.left..it.right }
    val from = here.maxOfOrNull { it.left } ?: -Float.MAX_VALUE
    val to = here.minOfOrNull { it.right } ?: Float.MAX_VALUE
    val column = filter { it === nearest || it.left < nearest.right && it.right > nearest.left && it.right > from && it.left < to }
    val reached = column.filter { it.top <= finger.y }.ifEmpty { listOf(column.minBy { it.top }) }
    val lowest = reached.maxOf { it.top }
    val line = reached.filter { it.top == lowest }.minBy { it.beside() }
    return Offset(finger.x.coerceIn(line.left, line.right), line.center.y)
}

/** The lines of a page for [inItsLine]. None when there are too many: whoever knows only the first ones would pull the finger up to them. */
internal fun Sequence<Rect>.asLines(): List<Rect> = take(MOST_LINES_OF_A_PAGE + 1).toList().takeIf { it.size <= MOST_LINES_OF_A_PAGE }.orEmpty().filter { it.width > 0 && it.height > 0 }

/** A file may name the right edge first, and the lower one. */
internal fun upright(left: Float, top: Float, right: Float, bottom: Float) = Rect(minOf(left, right), minOf(top, bottom), maxOf(left, right), maxOf(top, bottom))

/** So many letters at most, and no half of a sign at the end. */
internal fun String.cut(most: Int): String = if (length <= most) this else take(if (this[most - 1].isHighSurrogate()) most - 1 else most)

/** An address that is laid under a part of a page, as the file has it. */
internal class LinkOnAPage(val text: String, val spots: List<Rect>)

/** So many of a page are looked at, and so many lines of each. */
internal const val MOST_LINKS = 2_000
internal const val MOST_LINES_OF_A_LINK = 20
internal const val MOST_LINES_OF_A_PAGE = 2_000

/** The one under the finger, or the nearest that is no further than [reach]. Of two that lie over each other the smaller one. */
internal fun Sequence<LinkOnAPage>.under(finger: Offset, reach: Float): LinkOnAPage? {
    var best: LinkOnAPage? = null
    var way = Float.MAX_VALUE
    var room = Float.MAX_VALUE
    for (link in take(MOST_LINKS)) for (spot in link.spots.take(MOST_LINES_OF_A_LINK)) {
        val far = hypot(maxOf(spot.left - finger.x, 0f, finger.x - spot.right), maxOf(spot.top - finger.y, 0f, finger.y - spot.bottom))
        val large = abs(spot.width * spot.height)
        // What is no number is never nearer than anything.
        if (far <= reach && (far < way || far == way && large < room)) { best = link; way = far; room = large }
    }
    return best
}
