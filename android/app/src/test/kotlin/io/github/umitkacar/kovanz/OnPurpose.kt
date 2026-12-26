package io.github.umitkacar.kovanz

import org.junit.Assert.assertEquals

/** One thing that [PageCheck] finds and that shall stay: on which page, which words of it, and why. */
internal class OnPurpose(/** Null: on every page that has it. */ val page: String?, val kind: PageCheck.Kind, val words: String, val why: String) {
    fun isIt(wrong: PageCheck.Wrong) = (page == null || wrong.page == page) && wrong.kind == kind && words in wrong.what
}

/**
 * Nothing is wrong but what is so [onPurpose], every page was reached, and at least [texts] texts and [steps] steps were looked at. All of it is
 * said at once. What is written there and is not found any more goes from there: [isAll] says that this walk had to find it.
 */
internal fun PageCheck.isRight(onPurpose: List<OnPurpose>, notReached: List<String>, texts: Int, steps: Int, isAll: Boolean = false) {
    val tooFew = listOfNotNull("only ${this.texts} texts and ${this.steps} steps were looked at".takeIf { this.texts < texts || this.steps < steps })
    assertEquals("", (notReached.map { "not reached: $it" } + tooFew + wrong.filter { one -> onPurpose.none { it.isIt(one) } }).joinToString("\n"))
    if (isAll) assertEquals("not so any more", emptyList<String>(), onPurpose.filter { one -> wrong.none(one::isIt) }.map { "${it.page}: ${it.kind}: ${it.words}" })
}

/**
 * What went wrong and where, for a page that was not reached: the red one has the trace of its comparison alone. Of each cause its first line and
 * [frames] places in Compose; those of the app are all said, however deep they stand.
 */
internal fun Throwable.withItsWay(frames: Int = 30): String = generateSequence(this) { it.cause }.take(4).joinToString("\n  caused by ") { one ->
    val places = one.stackTrace.filter { it.isOurs() || it.className.startsWith("androidx.compose.") }
    (listOf(one.toString().lineSequence().first().take(300)) + places.filterIndexed { i, place -> i < frames || place.isOurs() }.map { "    at $it" }).joinToString("\n")
}

private fun StackTraceElement.isOurs() = className.startsWith("io.github.umitkacar.kovanz.")
