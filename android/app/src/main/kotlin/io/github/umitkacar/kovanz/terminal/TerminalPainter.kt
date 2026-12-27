package io.github.umitkacar.kovanz.terminal

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.compose.ui.graphics.toArgb
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** Draws a picture in letters of one size. A letter never moves its neighbours: each stands where its column begins. */
internal class TerminalPainter(size: Float, private val density: Float) {
    private val faces = List(4) { Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, it)
        textSize = size
        // Two signs that become one would no longer stand in their columns.
        fontFeatureSettings = "'liga' 0, 'calt' 0"
    } }
    private val plain = faces[0]
    private val rise = -plain.fontMetrics.ascent
    private val fill = Paint()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = max(1f, size / 14) }

    val cell = Dots(plain.measureText("M"), ceil(plain.fontMetrics.descent + rise))
    /** A cell ends at a whole dot, and the letters a little before it. A frame goes on in the next row, so it fills the cell. */
    private val fills = cell.y / (plain.fontMetrics.descent + rise)
    /** Plain letters all have the width of a cell, so a run of them can be drawn at once. */
    private val isEven = faces.map { face -> SAMPLE.all { abs(face.measureText(it.toString()) - cell.x) < 0.01f } }

    private val paper = Ink.paper.toArgb()
    private val text = Ink.text.toArgb()
    private val mark = Ink.cursor.toArgb()

    /** How a cell looks in the end. */
    private inner class Look(pen: Pen, isMarked: Boolean) {
        val face = (if (Pen.Look.BOLD in pen.looks) Typeface.BOLD else 0) or (if (Pen.Look.ITALIC in pen.looks) Typeface.ITALIC else 0)
        /** Null: nothing has to be painted under it. */
        val ground: Int?
        val ink: Int
        val line: Int

        init {
            val isTurned = Pen.Look.TURNED in pen.looks
            val front = if (isTurned) pen.paper else pen.ink
            val back = if (isTurned) pen.ink else pen.paper
            // A bold letter in one of the eight dark colours gets the light one of the same name, as on the iPhone.
            val strong = if (front is Tint.Numbered && front.number < 8 && face and Typeface.BOLD != 0) Tint.Numbered(front.number + 8) else front
            val under = back?.let(TerminalColours::argb) ?: if (isTurned) text else null
            val full = strong?.let(TerminalColours::argb) ?: if (isTurned) paper else text
            ground = if (isMarked) mark else under
            ink = if (isMarked) paper else if (Pen.Look.FAINT in pen.looks) between(full, under ?: paper) else full
            line = if (isMarked) paper else pen.line?.let(TerminalColours::argb) ?: ink
        }
    }

    private fun between(one: Int, other: Int): Int {
        fun part(shift: Int) = ((one shr shift and 0xff) + (other shr shift and 0xff)) / 2 shl shift
        return (0xff shl 24) or part(16) or part(8) or part(0)
    }

    /** Draws what is on the glass, whose upper left corner is [corner] of the picture. [isAwake]: keys go to this cursor. */
    fun draw(canvas: Canvas, glass: Glass, corner: Dots, width: Float, height: Float, marked: Marked?, isAwake: Boolean) {
        canvas.drawColor(paper)
        // A row that begins between two dots would share one with its neighbour, and a frame has a gap there.
        val offset = Dots(corner.x, corner.y.roundToInt().toFloat())
        val first = (offset.y / cell.y).toInt().coerceAtLeast(0)
        val last = ((offset.y + height) / cell.y).toInt().coerceAtMost(glass.rows.size - 1)
        for (row in first..last) inItsRow(canvas, row, offset, width) { top -> row(canvas, glass, row, top, offset.x, width, marked) }
        glass.cursor?.let { inItsRow(canvas, it.row, offset, width) { top -> cursor(canvas, glass, it, it.column * cell.x - offset.x, top, isAwake) } }
    }

    /** Marks can pile up far beyond their letter. What is higher than a row is cut there, so that no row lies on another. */
    private inline fun inItsRow(canvas: Canvas, row: Int, offset: Dots, width: Float, draw: (top: Float) -> Unit) {
        val top = row * cell.y - offset.y
        canvas.save()
        canvas.clipRect(0f, top, width, top + cell.y)
        draw(top)
        canvas.restore()
    }

    private fun row(canvas: Canvas, glass: Glass, row: Int, top: Float, shift: Float, width: Float, marked: Marked?) {
        val cells = glass.rows[row]
        var column = 0
        var at = 0
        while (at < cells.size) {
            val cell = cells[at]
            val x = column * this.cell.x - shift
            if (x >= width) return
            val isMarked = marked != null && (TextPlace(row, column) in marked || TextPlace(row, column + cell.width - 1) in marked)
            // As far as nothing changes it is one stroke of the brush: no seams, and few of them.
            var end = at + 1
            var wide = cell.width
            while (end < cells.size && cells[end].pen == cell.pen && cells[end].width == 1 && cell.width == 1 &&
                (marked != null && TextPlace(row, column + wide) in marked) == isMarked) { wide++; end++ }
            if (x + wide * this.cell.x > 0) run(canvas, cells.subList(at, end), Look(cell.pen, isMarked), cell.pen, x, top, wide)
            column += wide
            at = end
        }
    }

    private fun run(canvas: Canvas, cells: List<Cell>, look: Look, pen: Pen, x: Float, top: Float, wide: Int) {
        val right = x + wide * cell.x
        look.ground?.let { fill.color = it; canvas.drawRect(x, top, right, top + cell.y, fill) }
        if (Pen.Look.HIDDEN in pen.looks) return
        val face = faces[look.face]
        face.color = look.ink
        val base = top + rise
        var at = 0
        while (at < cells.size) {
            var end = at
            if (isEven[look.face]) while (end < cells.size && cells[end].text.let { it.length == 1 && it[0] in ' '..'~' }) end++
            if (end > at) {
                val word = cells.subList(at, end).joinToString("") { it.text }
                if (word.isNotBlank()) canvas.drawText(word, x + at * cell.x, base, face)
                at = end
            } else {
                letter(canvas, cells[at], x + at * cell.x, base, face)
                at++
            }
        }
        lines(canvas, pen, look, x, right, top, base)
    }

    /** One that is wider than its place is made narrower: it must not lie over the next one. What is joined to a letter keeps to its place as well: such a mark can reach far to both sides and has no width. */
    private fun letter(canvas: Canvas, cell: Cell, x: Float, base: Float, face: Paint) {
        val room = cell.width * this.cell.x
        if (cell.text == DOT) {
            // Android has this sign only as a coloured picture. In a terminal it is a dot in the colour of the text.
            fill.color = face.color
            canvas.drawCircle(x + room / 2, base - this.cell.x * 0.55f, this.cell.x * 0.42f, fill)
            return
        }
        // The same for every other sign of one place that could be a letter or a picture.
        val text = if (cell.width == 1 && cell.text.length == 1 && cell.text[0] > '\u2000') cell.text + AS_TEXT else cell.text
        val wide = face.measureText(text)
        if (wide <= 0f) return
        val isFrame = cell.text[0] in '\u2500'..'\u259f'
        if (wide > room || isFrame) face.textScaleX = room / wide
        val isJoined = cell.text.length > 1
        if (isJoined || isFrame) canvas.save()
        if (isJoined) canvas.clipRect(x, base - rise, x + room, base - rise + this.cell.y)
        if (isFrame) canvas.scale(1f, fills, x, base - rise)
        canvas.drawText(text, if (wide < room && !isFrame) x + (room - wide) / 2 else x, base, face)
        if (isJoined || isFrame) canvas.restore()
        face.textScaleX = 1f
    }

    private fun lines(canvas: Canvas, pen: Pen, look: Look, x: Float, right: Float, top: Float, base: Float) {
        val thick = line.strokeWidth
        fun stroke(y: Float, color: Int = look.line) { line.color = color; canvas.drawLine(x, y, right, y, line) }
        val foot = minOf(base + 2.5f * thick, top + cell.y - thick)
        when (pen.under) {
            Pen.Under.NONE -> Unit
            Pen.Under.SINGLE -> stroke(foot)
            Pen.Under.DOUBLE -> { stroke(foot - 1.5f * thick); stroke(foot + thick / 2) }
            Pen.Under.CURLED -> {
                line.color = look.line
                val wave = cell.x / 2
                val path = Path().apply { moveTo(x, foot); var at = x; var side = -1f
                    while (at < right) { quadTo(at + wave / 2, foot + side * 2 * thick, at + wave, foot); at += wave; side = -side } }
                canvas.save(); canvas.clipRect(x, top, right, top + cell.y); canvas.drawPath(path, line); canvas.restore()
            }
            Pen.Under.DOTTED, Pen.Under.DASHED -> {
                line.color = look.line
                val part = if (pen.under == Pen.Under.DOTTED) thick else cell.x / 2
                var at = x
                while (at < right) { canvas.drawLine(at, foot, minOf(at + part, right), foot, line); at += 2 * part }
            }
        }
        if (Pen.Look.STRUCK in pen.looks) stroke(base - rise * 0.32f, look.ink)
        if (Pen.Look.OVERLINED in pen.looks) stroke(top + thick / 2, look.ink)
    }

    /** Shapes as in `CSI n SP q`: a block, a line under the letter, a line before it. One that takes no key is only a frame. */
    private fun cursor(canvas: Canvas, glass: Glass, at: Cursor, x: Float, top: Float, isAwake: Boolean) {
        var column = 0
        val under = glass.rows.getOrNull(at.row)?.firstOrNull { cell -> (at.column < column + cell.width).also { if (!it) column += cell.width } }
        val left = if (under == null) x else x - (at.column - column) * cell.x
        val right = left + (under?.width ?: 1) * cell.x
        fill.color = mark
        when {
            !isAwake -> { line.color = mark; val half = line.strokeWidth / 2; canvas.drawRect(left + half, top + half, right - half, top + cell.y - half, line) }
            glass.cursorShape in 3..4 -> canvas.drawRect(left, top + cell.y - 2 * density, right, top + cell.y, fill)
            glass.cursorShape in 5..6 -> canvas.drawRect(left, top, left + 2 * density, top + cell.y, fill)
            else -> {
                canvas.drawRect(left, top, right, top + cell.y, fill)
                if (under != null && Pen.Look.HIDDEN !in under.pen.looks) {
                    val face = faces[Look(under.pen, false).face]
                    face.color = paper
                    letter(canvas, under, left, top + rise, face)
                }
            }
        }
    }

    private companion object {
        const val SAMPLE = "iMW.10_~|"
        const val DOT = "\u23fa"
        const val AS_TEXT = '\ufe0e'
    }
}
