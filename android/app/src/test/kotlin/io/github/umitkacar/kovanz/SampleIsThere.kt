package io.github.umitkacar.kovanz

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import io.github.umitkacar.kovanz.link.AppModel

private val lookAround = hasText("Look around without a computer") or hasText("Bilgisayar olmadan göz atın")

/** The app first reads from its file whether it is paired, and shows nothing until it knows. Then the first page stands there, and the sample hive is one tap away. */
internal fun AndroidComposeTestRule<*, MainActivity>.waitsForTheSample() {
    waitUntil(20_000) { waitForIdle(); ViewModelProvider(activity)[AppModel::class.java].isKnown }
    waitForIdle()
    // With large letters, and on a phone on its side, it stands at the end of the page.
    onNode(lookAround).run { if (hasNoFoot(activity)) performScrollTo() }
    onNode(lookAround).performClick()
    waitForIdle()
}

private fun hasNoFoot(activity: MainActivity) = activity.resources.configuration.run { fontScale >= 1.5f || screenWidthDp > screenHeightDp && screenHeightDp < 480 }
