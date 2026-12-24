package io.github.umitkacar.kovanz

import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.lifecycle.ViewModelProvider
import io.github.umitkacar.kovanz.link.AppModel

/** The app first reads from its file whether it is paired, and shows nothing until it knows. The sample hive begins only then. */
internal fun AndroidComposeTestRule<*, MainActivity>.waitsForTheSample() {
    waitUntil(20_000) { waitForIdle(); ViewModelProvider(activity)[AppModel::class.java].isKnown }
    waitForIdle()
}
