package io.github.umitkacar.kovanz

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import org.junit.Assert.assertTrue
import org.robolectric.Shadows.shadowOf

/** Somebody reads the screen by ear and finger. */
internal fun Activity.isReadAloud() {
    val manager = getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    shadowOf(manager).setEnabled(true)
    shadowOf(manager).setTouchExplorationEnabled(true)
}

/** As a screen reader does it at a swipe. On the thread of the page. */
internal fun SemanticsNode.takesTheFrame() =
    assertTrue("the frame stands there", (root as ViewRootForTest).view.accessibilityNodeProvider.performAction(id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null))

/** The frame has gone to a place outside of this app, to the clock or to a keyboard. On the thread of the page. */
internal fun SemanticsNode.losesTheFrame() =
    assertTrue("the frame stood there", (root as ViewRootForTest).view.accessibilityNodeProvider.performAction(id, AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null))

/** The words that have the focus: there a screen reader goes on. */
internal fun SemanticsNodeInteractionsProvider.ledTo(): List<String> =
    onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Focused, true), useUnmergedTree = true).fetchSemanticsNodes().map { node -> node.all().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.joinToString("|") { it.text } }

/** What another part of the page covers is not given to Android, and a screen reader neither finds it nor is told of it. On the thread of the page. */
internal fun SemanticsNode.isThereForAReader(): Boolean {
    val page = root as ViewRootForTest
    page.forceAccessibilityForTesting(true)
    // While no reader is on, Compose gives an empty node for what is covered, and one without a class.
    try { return page.view.accessibilityNodeProvider.createAccessibilityNodeInfo(id)?.className != null } finally { page.forceAccessibilityForTesting(false) }
}

/** The parts of the page in the order in which a screen reader goes through them, as Compose gives it to Android. On the thread of the page. */
internal fun SemanticsNode.wayOfTheReader(): List<Int> {
    val page = root as ViewRootForTest
    // Compose lays the way only while somebody listens, and under Robolectric nobody does.
    page.forceAccessibilityForTesting(true)
    try {
        val provider = page.view.accessibilityNodeProvider
        val next = all().mapNotNull { one ->
            val info = provider.createAccessibilityNodeInfo(one.id) ?: return@mapNotNull null
            provider.addExtraDataToAccessibilityNodeInfo(one.id, info, BEFORE, Bundle())
            info.extras.getInt(BEFORE, -1).takeIf { it != -1 }?.let { one.id to it }
        }.toMap()
        return generateSequence((next.keys - next.values.toSet()).single()) { next[it] }.toList()
    } finally { page.forceAccessibilityForTesting(false) }
}
private const val BEFORE = "android.view.accessibility.extra.EXTRA_DATA_TEST_TRAVERSALBEFORE_VAL"

private fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }
