package io.github.umitkacar.kovanz

import android.os.Bundle
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.constrain
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toSize
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * What a page owes to whoever hears, sees or touches it, measured on the page that stands there. Compose has a check of its own
 * (ui-test-junit4-accessibility); under Robolectric it checks nothing and says so in the log alone.
 */
internal class PageCheck(private val screen: ComposeTestRule) {
    /** What is quickest for a person comes first. */
    enum class Kind { SMALL, NO_NAME, SAME_NAME, NO_ROLE, HIDDEN, CUT, OVERLAID, PALE, ORDER, HEADING, SPOKEN }
    data class Wrong(val page: String, val kind: Kind, val what: String) { override fun toString() = "$page: $kind: $what" }

    /** Something about one text in one glass. [place]: the part of the text that is meant. */
    private class Doubt(val kind: Kind, val what: String, val place: Rect? = null)

    private val found = linkedSetOf<Wrong>()
    /** Of the page that is looked at: what was wrong with a text in every glass that showed it. */
    private val doubts = linkedMapOf<String, Map<String, Doubt>>()
    /** By page, in the order in which they were opened, and by kind. */
    val wrong: List<Wrong> get() { val pages = found.map { it.page }.distinct(); return found.sortedWith(compareBy({ pages.indexOf(it.page) }, { it.kind }, { it.what })) }
    /** How many steps from one place to the next were read. None at all would be a check of nothing. */
    var steps = 0; private set
    /** How many texts were measured against their ground. */
    var texts = 0; private set

    /** The page from its head to its foot, wherever it stands: a talk stands at its foot. [isPage]: a question or a menu over a page needs no heading of its own. */
    fun look(page: String, isPage: Boolean = true) {
        screen.waitForIdle()
        doubts.clear()
        var up = 0
        while (up < MOST_STEPS && moves(-1)) up++
        if (isPage && top(false).fetchSemanticsNode().all().none { SemanticsProperties.Heading in it.config }) says(page, Kind.HEADING, "no heading")
        var down = 0
        do { glass(page) } while (down < MOST_STEPS && moves(1).also { if (it) down++ })
        repeat(maxOf(down - up, 0)) { moves(-1) }
        repeat(maxOf(up - down, 0)) { moves(1) }
        for (doubt in doubts.values.flatMap { it.values }) says(page, doubt.kind, doubt.what)
        speaks(page)
    }

    /** [place] lights up with [light], and it can be seen beside what lies around it and in it: 3 to 1, as for every sign without words. */
    fun lights(page: String, place: SemanticsNodeInteraction, light: () -> Unit) {
        fun colours() = place.captureToImage().toPixelMap().let { map -> List(map.height * map.width) { map[it % map.width, it / map.width] } }
        val before = colours()
        light()
        screen.waitForIdle()
        val changed = colours().zip(before).filter { (now, then) -> now != then }
        val lit = changed.groupingBy { it.first }.eachCount().maxByOrNull { it.value }?.key ?: return says(page, Kind.PALE, "nothing lights up")
        val least = listOf(before.first(), before.groupingBy { it }.eachCount().maxBy { it.value }.key).minOf { ratio(lit, it) }
        if (least < 3f) says(page, Kind.PALE, "%.1f of 3.0: what lights up".format(least))
    }

    private fun says(page: String, kind: Kind, what: String) { found += Wrong(page, kind, what) }

    private fun glass(page: String) {
        val merged = top(false).fetchSemanticsNode().all()
        hand(page, merged)
        order(page, merged)
        eye()
        heads(page, top(true).fetchSemanticsNode().heard())
    }

    /** What lies over everything else. */
    private fun top(isUnmerged: Boolean): SemanticsNodeInteraction = screen.onAllNodes(isRoot(), isUnmerged).run { get(fetchSemanticsNodes().lastIndex) }

    /** One glass further down or up. False: there is nothing more. */
    private fun moves(way: Int): Boolean {
        fun mover() = top(false).fetchSemanticsNode().all().filter { SemanticsProperties.VerticalScrollAxisRange in it.config && SemanticsActions.ScrollBy in it.config }.maxByOrNull { it.boundsInRoot.height }
        val one = mover() ?: return false
        val range = one.config[SemanticsProperties.VerticalScrollAxisRange]
        val before = screen.runOnUiThread { range.value() }
        if (screen.runOnUiThread { if (way > 0) before >= range.maxValue() else before <= 0f }) return false
        screen.runOnUiThread { one.config[SemanticsActions.ScrollBy].action!!(0f, way * one.boundsInRoot.height * 0.7f) }
        screen.waitForIdle()
        return mover()?.let { now -> screen.runOnUiThread { now.config[SemanticsProperties.VerticalScrollAxisRange].value() } != before } == true
    }

    private fun hand(page: String, nodes: List<SemanticsNode>) {
        val finger = 48 * screen.density.density - 0.5f
        val places = nodes.filter { SemanticsActions.OnClick in it.config && it.isWhole() && !it.isUnheard() }
        for (one in places) {
            val name = one.words()
            val said = one.name()
            if (name.isEmpty()) says(page, Kind.NO_NAME, said)
            if (listOf(SemanticsProperties.Role, SemanticsActions.SetText).none { it in one.config }) says(page, Kind.NO_ROLE, said)
            val reach = one.touchBoundsInRoot
            if (reach.width < finger || reach.height < finger) says(page, Kind.SMALL, "${one.dp()}: $said")
            // The room that Android adds around a small place is no room where somebody else stands.
            else if (one.size.width < finger || one.size.height < finger)
                places.firstOrNull { it.id != one.id && it.boundsInRoot.overlaps(reach) && it !in one && one !in it }?.let { says(page, Kind.SMALL, "${one.dp()}, beside \"${it.words()}\": $said") }
        }
        places.groupBy { listOf(it.words(), it.config.getOrNull(SemanticsProperties.StateDescription), it.config.getOrNull(SemanticsActions.OnClick)?.label) }
            .filter { (name, all) -> name.first()!!.isNotEmpty() && all.size > 1 }.forEach { (name, all) -> says(page, Kind.SAME_NAME, "${all.size} places: ${name.first()}") }
    }

    /** The way of the reader aloud through the page, as Compose gives it to Android: down, and in a line to the right. */
    private fun order(page: String, nodes: List<SemanticsNode>) {
        val byId = nodes.associateBy { it.id }
        val ways: List<Pair<SemanticsNode, SemanticsNode>> = screen.runOnUiThread {
            val root = nodes.first().root as ViewRootForTest
            val provider = root.view.accessibilityNodeProvider ?: return@runOnUiThread emptyList()
            // Compose lays the way only while somebody listens, and under Robolectric nobody does.
            root.forceAccessibilityForTesting(true)
            try {
                nodes.filter { !it.isRoot }.mapNotNull { one ->
                    val info = provider.createAccessibilityNodeInfo(one.id) ?: return@mapNotNull null
                    provider.addExtraDataToAccessibilityNodeInfo(one.id, info, BEFORE, Bundle())
                    byId[info.extras.getInt(BEFORE, -1)]?.let { one to it }
                }
            } finally {
                root.forceAccessibilityForTesting(false)
            }
        }
        steps += ways.size
        for ((one, next) in ways) {
            val (a, b) = one.boundsInRoot to next.boundsInRoot
            if (a.isEmpty || b.isEmpty || one in next || next in one || one.floatsOver(next) || next.floatsOver(one)) continue
            val isUp = b.bottom <= a.top + 1 && b.left < a.right && a.left < b.right
            val isBack = b.right <= a.left + 1 && minOf(a.bottom, b.bottom) - maxOf(a.top, b.top) > minOf(a.height, b.height) / 2
            if (isUp || isBack) says(page, Kind.ORDER, "${if (isUp) "upwards" else "backwards"}: \"${one.name()}\", then \"${next.name()}\"${between(one, next)}")
        }
    }

    /** From which part of the page to which, when both have a name: the words on a glass change with the language and the letters, and these do not. */
    private fun between(one: SemanticsNode, next: SemanticsNode): String {
        val (from, to) = listOf(one, next).map { node -> generateSequence(node) { it.parent }.firstOrNull { it.config.getOrNull(SemanticsProperties.IsTraversalGroup) == true }?.config?.getOrNull(SemanticsProperties.TestTag) }
        return if (from == null || to == null) "" else " ($from to $to)"
    }

    /**
     * What stands on the glass, and where it begins. A dialog and a menu have windows of their own, and Compose knows them only by the place
     * below their root: with the root itself it draws the page that lies behind.
     */
    private inner class Picture {
        private val place = listOf(isDialog(), isPopup()).firstOrNull { own -> top(true).fetchSemanticsNode().all().any(own::matches) }
            ?.let { own -> screen.onAllNodes(own, useUnmergedTree = true).run { get(fetchSemanticsNodes().lastIndex) } } ?: top(true)
        private val pixels: PixelMap = place.captureToImage().toPixelMap()
        private val begin: Offset = place.fetchSemanticsNode().boundsInRoot.topLeft

        fun colour(at: Offset): Color? = (at - begin).run { if (x >= 0 && y >= 0 && x < pixels.width && y < pixels.height) pixels[x.toInt(), y.toInt()] else null }
        fun colours(part: Rect): Map<Color, Int> {
            val counts = mutableMapOf<Color, Int>()
            val at = part.translate(-begin)
            for (y in at.top.toInt().coerceAtLeast(0) until at.bottom.toInt().coerceAtMost(pixels.height)) for (x in at.left.toInt().coerceAtLeast(0) until at.right.toInt().coerceAtMost(pixels.width)) counts.merge(pixels[x, y], 1, Int::plus)
            return counts
        }
    }

    /** One step in which a text can be read is enough: what floats over a list covers each line of it once, and lets it go again. */
    private fun eye() {
        // While the picture is taken a page may get its texts or change them. Then it shows other ones than those that are asked here.
        fun stand() = top(true).fetchSemanticsNode().all().filter { SemanticsActions.GetTextLayoutResult in it.config }.map { Triple(it.id, it.boundsInRoot, it.words()) }
        lateinit var picture: Picture
        var tries = 0
        do {
            screen.waitForIdle()
            val before = stand()
            picture = Picture()
        } while (stand() != before && ++tries < 5)
        val root = top(true).fetchSemanticsNode()
        val said = root.heard().joinToString("\n") { it.words() }
        val unsaid = mutableSetOf<Int>()
        fun shown(one: SemanticsNode): List<SemanticsNode> {
            if (!one.config.isClearingSemantics || one.config.any()) return listOf(one) + one.children.flatMap { shown(it) }
            // Kept from the ear without a word: it lies under another page. Where the eye still finds it, it is a part of this one.
            val inside = one.children.flatMap { it.all() }
            return if (picture.shows(inside)) inside.onEach { if (it.words() !in said) unsaid += it.id } else emptyList()
        }
        val whole = mutableListOf<Pair<SemanticsNode, String>>()
        val now = linkedMapOf<Int, MutableMap<String, Doubt>>()
        for (one in shown(root)) {
            val layout = one.layout() ?: continue
            val words = layout.layoutInput.text.text.take(60)
            if (words.isBlank()) continue
            val seen = one.boundsInRoot
            val above = generateSequence(one.parent) { it.parent }.toList()
            val list = above.firstOrNull { it.scrolls() }
            // Out of the glass altogether, and so without a width too: another step brings it.
            if (seen.isEmpty && list != null) continue
            val wrong = mutableMapOf<String, Doubt>()
            // One that is higher than its list is never there as a whole.
            val isThere = seen.height >= minOf(one.size.height.toFloat(), list?.boundsInRoot?.height ?: Float.MAX_VALUE) * 0.6f
            if (one.size.height - seen.height > 2 && above.none { SemanticsProperties.VerticalScrollAxisRange in it.config } || one.size.width - seen.width > 2 && above.none { SemanticsProperties.HorizontalScrollAxisRange in it.config }) wrong["hidden"] = Doubt(Kind.HIDDEN, words)
            else if (!isThere) continue
            if (one.id in unsaid) wrong["unsaid"] = Doubt(Kind.HIDDEN, "it can be seen and is not read out: $words")
            if (layout.didOverflowHeight || (0 until layout.lineCount).any { layout.isLineEllipsized(it) || layout.getLineRight(it) - layout.getLineLeft(it) > layout.size.width + 1 }) wrong["cut"] = Doubt(Kind.CUT, words)
            now[one.id] = wrong
            whole += one to words
            // What cannot be pressed now may be pale.
            if (!isThere || (above + one).any { SemanticsProperties.Disabled in it.config }) continue
            picture.pale(layout, seen)?.let { wrong["pale"] = Doubt(Kind.PALE, "$it: $words") }
            texts++
        }
        for ((i, first) in whole.withIndex()) for ((other, words) in whole.drop(i + 1)) {
            val one = first.first
            val common = one.boundsInRoot.intersect(other.boundsInRoot)
            if (common.width > 1 && common.height > 1 && common.width * common.height > 0.25f * minOf(one.boundsInRoot.area(), other.boundsInRoot.area()))
                now.getValue(one.id)["over ${other.id}"] = Doubt(Kind.OVERLAID, "\"${first.second.take(40)}\" and \"${words.take(40)}\"", common.translate(-one.positionInRoot))
        }
        for ((one, words) in whole) doubts.merge("${one.id} $words", now.getValue(one.id)) { before, wrong ->
            before.mapNotNull { (key, old) ->
                val new = wrong[key] ?: return@mapNotNull null
                // Another part of the same long text: each of the two was free once.
                val place = if (old.place != null && new.place != null) old.place.intersect(new.place).also { if (it.width <= 1 || it.height <= 1) return@mapNotNull null } else null
                key to Doubt(old.kind, old.what, place)
            }.toMap()
        }
    }

    /** The letters of [nodes] stand in the picture where they would be drawn. Those of a page above leave their marks elsewhere. */
    private fun Picture.shows(nodes: List<SemanticsNode>): Boolean {
        var points = 0
        var marks = 0
        var hasWords = false
        for (one in nodes) {
            val layout = one.layout() ?: continue
            val seen = one.boundsInRoot
            if (layout.size.width < 1 || layout.size.height < 1 || layout.layoutInput.text.isBlank()) continue
            val ground = colours(seen).maxByOrNull { it.value }?.key ?: continue
            hasWords = true
            val at = one.layoutInfo.coordinates.positionInRoot().round()
            for (point in layout.points()) {
                val place = Offset(at.x + point.x + 0.5f, at.y + point.y + 0.5f)
                if (!seen.contains(place)) continue
                points++
                if (colour(place)?.let { ratio(it, ground) >= 1.15f } == true) marks++
            }
        }
        // Words of which nothing could be drawn are not said to be covered: nobody knows.
        return hasWords && marks >= points * 0.8f
    }

    /** Where its letters are full: drawn alone, black on white, for their own colour may let something through. */
    private fun TextLayoutResult.points(): List<IntOffset> {
        val alone = ImageBitmap(size.width, size.height).also { paper ->
            Canvas(paper).run {
                drawRect(Rect(Offset.Zero, size.toSize()), Paint().apply { color = Color.White })
                multiParagraph.paint(this, Color.Black)
            }
        }.toPixelMap()
        val dark = List(alone.height * alone.width) { alone[it % alone.width, it / alone.width].luminance() }
        val full = dark.min() + 0.05f
        return if (full > 0.9f) emptyList() else dark.indices.filter { dark[it] <= full }.map { IntOffset(it % alone.width, it / alone.width) }
    }

    /** Null: it can be read. */
    private fun Picture.pale(layout: TextLayoutResult, place: Rect): String? {
        val counts = colours(place)
        val text = layout.layoutInput
        val isLarge = text.style.fontSize.run { isSp && (value >= 24 || value >= 18.66f && (text.style.fontWeight?.weight ?: 400) >= 700) }
        val need = if (isLarge) 3f else 4.5f
        // What a search has found stands on a ground of its own, and not on that of the words around it.
        val (marked, parts) = text.text.spanStyles.map { it.item }.partition { it.background.isSpecified && it.background.alpha == 1f }
        marked.minOfOrNull { ratio(it.color.takeOrElse { text.style.color }.compositeOver(it.background), it.background) }?.let { if (it < need - 0.05f) return "%.1f of %.1f".format(it, need) }
        val colours = (listOf(text.style.color) + parts.map { it.color }).filter { it.isSpecified }
        val grounds = groundsOf(counts.filterKeys { one -> marked.none { it.background.isLike(one) } }, colours).ifEmpty { return null }
        colours.minOfOrNull { colour -> grounds.minOf { ratio(colour.compositeOver(it), it) } }?.let { if (it < need - 0.05f) return "%.1f of %.1f".format(it, need) }
        // What was drawn: a page that is pale as a whole shows only there. A thin letter does not reach its full colour.
        val drawn = counts.keys.maxOf { ratio(it, grounds.first()) }
        return if (drawn < need * 0.7f) "%.1f of %.1f as drawn".format(drawn, need) else null
    }

    private fun Color.isLike(other: Color) = abs(red - other.red) + abs(green - other.green) + abs(blue - other.blue) < 0.06f

    /**
     * What lies behind letters of [colours]. A ground that goes from one colour to another has many, each of them rarer than that of thick
     * letters, so the letters do not count, and what is nearly the same counts together. The first one has the most of the place.
     */
    private fun groundsOf(counts: Map<Color, Int>, colours: List<Color>): List<Color> {
        val (letters, rest) = counts.entries.partition { (one) -> colours.any { it.isLike(one) } }
        // Letters never fill the half of their place: there the ground has their colour.
        if (letters.sumOf { it.value } * 2 > counts.values.sum()) return listOf(letters.maxBy { it.value }.key)
        val alike = rest.groupBy { (one) -> Triple((one.red * 15).roundToInt(), (one.green * 15).roundToInt(), (one.blue * 15).roundToInt()) }.values.sortedByDescending { all -> all.sumOf { it.value } }
        return alike.filterIndexed { i, all -> i == 0 || all.sumOf { it.value } * 4 > rest.sumOf { it.value } }.map { all -> all.maxBy { it.value }.key }
    }

    private fun heads(page: String, nodes: List<SemanticsNode>) {
        for (one in nodes) {
            val style = one.layout()?.layoutInput?.style ?: continue
            if (!style.fontSize.isSp || style.fontSize.value < 20 || (style.fontWeight?.weight ?: 400) < 600) continue
            if ((sequenceOf(one) + generateSequence(one.parent) { it.parent }).none { SemanticsProperties.Heading in it.config || SemanticsActions.OnClick in it.config || SemanticsProperties.IsDialog in it.config }) says(page, Kind.HEADING, "looks like one and is none: ${one.words().take(60)}")
        }
    }

    /** What is said by itself: once, in one place, and not again with every second. */
    private fun speaks(page: String) {
        fun said() = top(true).fetchSemanticsNode().heard().filter { SemanticsProperties.LiveRegion in it.config && !it.isUnheard() }
        for (one in said()) if (generateSequence(one.parent) { it.parent }.any { SemanticsProperties.LiveRegion in it.config }) says(page, Kind.SPOKEN, "by two at once: ${one.allWords()}")
        said().map { it.allWords() }.filter { it.isNotEmpty() }.groupBy { it }.filter { it.value.size > 1 }.keys.forEach { says(page, Kind.SPOKEN, "twice: $it") }
        val heard = List(5) { screen.mainClock.advanceTimeBy(1_100); screen.waitForIdle(); said().map { it.allWords() } }
        if (heard.distinct().size > 3) says(page, Kind.SPOKEN, "again with every second: ${heard.last()}")
    }

    private fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }
    /** Without what the app keeps from the ear. The tree of the single places names that too. */
    private fun SemanticsNode.heard(): List<SemanticsNode> = listOf(this) + if (config.isClearingSemantics) emptyList() else children.flatMap { it.heard() }
    /** Null: there is no text in it, or it stands nowhere any more. */
    private fun SemanticsNode.layout(): TextLayoutResult? = config.getOrNull(SemanticsActions.GetTextLayoutResult)?.takeIf { layoutInfo.isAttached && layoutInfo.isPlaced }
        ?.let { ask -> mutableListOf<TextLayoutResult>().also { out -> screen.runOnUiThread { ask.action?.invoke(out) } }.firstOrNull()?.asOnTheGlass() }
    /**
     * A plain text that names no size is laid out for a test with the size of a bare Android paint, 12 dots, and not with that on the glass.
     * One that looks for a size that fits names none either, and hands out what stands on the glass.
     */
    private fun TextLayoutResult.asOnTheGlass(): TextLayoutResult = if (layoutInput.style.fontSize.isSpecified || hasItsOwnSize()) this else layoutInput.run {
        TextMeasurer(fontFamilyResolver, defaultLocaleList, density, layoutDirection, cacheSize = 0).measure(text, style, overflow, softWrap, maxLines, placeholders, constraints)
    }
    /** The size is always that on the glass, and the lines are when they give the same one. Lines that are cut off below give any size. */
    private fun TextLayoutResult.hasItsOwnSize(): Boolean {
        val lines = IntSize(ceil(minOf(multiParagraph.intrinsics.maxIntrinsicWidth, multiParagraph.width)).toInt(), ceil(multiParagraph.height).toInt())
        return layoutInput.constraints.constrain(lines) == size && lines.height <= size.height
    }
    private fun SemanticsNode.scrolls() = SemanticsProperties.VerticalScrollAxisRange in config || SemanticsProperties.HorizontalScrollAxisRange in config
    /** It stands before a list in which [other] moves, as the way to the end of a talk does. */
    private fun SemanticsNode.floatsOver(other: SemanticsNode) = generateSequence(other.parent) { it.parent }.any { it.scrolls() && this !in it && it.boundsInRoot.contains(boundsInRoot.center) }
    private operator fun SemanticsNode.contains(other: SemanticsNode) = generateSequence(other.parent) { it.parent }.any { it.id == id }
    private fun SemanticsNode.words() = (config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + listOfNotNull(config.getOrNull(SemanticsProperties.EditableText)?.text)).filter { it.isNotBlank() }.joinToString(" ")
    private fun SemanticsNode.name() = words().ifEmpty { config.getOrNull(SemanticsProperties.TestTag) ?: "$boundsInRoot" }
    private fun SemanticsNode.allWords() = all().map { it.words() }.filter { it.isNotEmpty() }.joinToString(" ")
    private fun SemanticsNode.isUnheard() = SemanticsProperties.HideFromAccessibility in config
    /** What the edge of a list cuts comes in whole with the next step. */
    private fun SemanticsNode.isWhole() = !boundsInRoot.isEmpty && boundsInRoot.height >= size.height - 0.5f && boundsInRoot.width >= size.width - 0.5f
    private fun SemanticsNode.dp() = size.toSize().run { "%.0f x %.0f".format(width / screen.density.density, height / screen.density.density) }
    private fun Rect.area() = width * height

    companion object {
        /** Under this name Compose says to a test whom the reader aloud takes next. */
        private const val BEFORE = "android.view.accessibility.extra.EXTRA_DATA_TEST_TRAVERSALBEFORE_VAL"
        private const val MOST_STEPS = 30

        /** WCAG 2: from 1, no difference, to 21. */
        fun ratio(one: Color, other: Color): Float = listOf(one.luminance(), other.luminance()).sorted().let { (dark, light) -> (light + 0.05f) / (dark + 0.05f) }
    }
}
