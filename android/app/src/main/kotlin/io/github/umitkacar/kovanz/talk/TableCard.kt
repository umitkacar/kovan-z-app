package io.github.umitkacar.kovanz.talk

import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.TalkTable
import io.github.umitkacar.kovanz.contract.WebAddress
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.namesOf

private const val LETTERS = 15

/** A table in her words. Its cells wrap, and one that is wider than the page goes sideways as a whole, as code does. */
@Composable
internal fun TableCard(table: TalkTable, ask: (WebAddress) -> Unit, copy: CustomAccessibilityAction) = BoxWithConstraints(Modifier.testTag("table")) {
    val colors = LocalPalette.current
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val plain = LocalTextStyle.current.merge(TextStyle(colors.textPrimary, LETTERS.sp, lineHeight = 21.sp))
    val bold = plain.copy(fontWeight = FontWeight.SemiBold)
    val rows = remember(table, colors, ask) { (listOf(table.heads) + table.rows).map { row -> row.map { styled(it, colors.honey, ask) } } }
    val addresses = remember(table) { (listOf(table.heads) + table.rows).map { TalkTable.addressesIn(it) } }
    val line = 1.dp
    val side = 10.dp
    // The largest letters need nearly the whole page for one word.
    val most = if (hasLargeLetters()) 0.9f else 0.6f
    val widths = remember(rows, plain, density, constraints.maxWidth, most) {
        with(density) {
            val page = constraints.maxWidth - 2 * line.roundToPx()
            fun width(words: AnnotatedString, style: TextStyle) = measurer.measure(words, style, softWrap = false).size.width
            // The cells of a column below each other are measured once: as wide as the widest line.
            val needs = table.heads.indices.map { n -> maxOf(width(rows[0][n], bold), width(belowEachOther(rows.drop(1).map { it[n] }), plain)) + 2 * side.roundToPx() }
            columnWidths(needs, page, (page * most).toInt()).map { (it - 2 * side.roundToPx()).coerceAtLeast(0).toDp() }
        }
    }
    val shape = RoundedCornerShape(14.dp)
    val soft = colors.cellStroke.copy(alpha = 0.5f)
    Column(Modifier.border(line, soft, shape).horizontalScroll(rememberScrollState()).padding(line)) {
        for ((at, row) in rows.withIndex()) {
            val said = if (at == 0) stringResource(R.string.table_columns, row.filter { it.isNotBlank() }.joinToString()) else inWords(rows[0], row)
            val opens = addresses[at].zip(namesOf(addresses[at])) { address, name ->
                CustomAccessibilityAction(stringResource(R.string.open_host, name)) { ask(address); true }
            }
            // The line under the first row is a strong one.
            val above = if (at == 1) colors.honey else soft
            Row(
                Modifier.clearAndSetSemantics { testTag = "row"; contentDescription = said; customActions = listOf(copy) + opens }
                    .drawBehind { if (at > 0) drawRect(above, size = Size(size.width, line.toPx())) }.padding(vertical = 9.dp),
            ) {
                for ((n, words) in row.withIndex()) {
                    val cells = remember(words) { CodeCells(words) }
                    Text(
                        words, Modifier.padding(horizontal = side).width(widths[n]).then(cells.under(colors.cellFill)), style = if (at == 0) bold else plain, onTextLayout = cells::isLaidOut,
                        textAlign = when (table.sides[n]) { TalkTable.Side.START -> TextAlign.Start; TalkTable.Side.CENTER -> TextAlign.Center; TalkTable.Side.END -> TextAlign.End },
                    )
                }
            }
        }
    }
}

private fun belowEachOther(cells: List<AnnotatedString>) = buildAnnotatedString { for ((at, cell) in cells.withIndex()) { if (at > 0) append('\n'); append(cell) } }

/** For example: Test: the pairing, State: green. A cell without words is said too, or the ear would take the next one for it. */
@Composable
private fun inWords(heads: List<AnnotatedString>, row: List<AnnotatedString>): String {
    val empty = stringResource(R.string.table_empty)
    return heads.zip(row).filter { (head, cell) -> head.isNotBlank() || cell.isNotBlank() }
        .joinToString { (head, cell) -> (if (head.isBlank()) "" else head.text + ": ") + cell.text.ifBlank { empty } }
}

/** Each column gets what it needs, up to [most]. What the page has left goes to those that need more. */
internal fun columnWidths(needs: List<Int>, page: Int, most: Int): List<Int> {
    val out = needs.map { minOf(it, most) }.toMutableList()
    var left = (page - out.sum()).coerceAtLeast(0)
    val short = needs.indices.filter { needs[it] > out[it] }.sortedBy { needs[it] }
    for ((n, at) in short.withIndex()) {
        val more = minOf(needs[at] - out[at], left / (short.size - n))
        out[at] += more
        left -= more
    }
    return out
}
