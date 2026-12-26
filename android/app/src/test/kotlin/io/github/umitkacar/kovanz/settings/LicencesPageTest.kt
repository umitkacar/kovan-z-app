package io.github.umitkacar.kovanz.settings

import android.app.Application
import androidx.activity.ComponentActivity
import android.content.ClipboardManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.isWhole
import io.github.umitkacar.kovanz.talk.NoMagnifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The work of others in the package: what the build wrote down, and the page that shows it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS")
class LicencesPageTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()
    private val parts = partsOf(ApplicationProvider.getApplicationContext<Application>().assets.open("licences.json").bufferedReader().use { it.readText() })
    private fun flat(text: String) = text.trim().replace(Regex("\\s+"), " ")
    private var closed = 0

    private fun show() {
        screen.setContent { LicencesPage { closed++ } }
        // The list is read away from the main thread.
        screen.waitUntil(10_000) { screen.onAllNodesWithText(parts.first().name).fetchSemanticsNodes().isNotEmpty() }
    }

    /** What the build chose for the package, asked on another road than the list was made. */
    @Test fun nothingInThePackageIsForgotten() {
        val chosen = System.getProperty("kovanz.parts")!!.split(" ")
        assertTrue("$chosen", chosen.size > 40 && chosen.any { it.startsWith("com.squareup.okhttp3:") })
        assertEquals(emptyList<String>(), chosen - parts.map { "${it.id}:${it.version}" }.toSet())
    }

    @Test fun everyPartHasItsTermsInFull() {
        for (part in parts) {
            assertTrue(part.id, part.name.isNotBlank() && part.version.isNotBlank() && part.licence.isNotBlank() && part.texts.isNotEmpty())
            for (licence in part.licence.split(", ")) {
                val (begins, ends) = when (licence) {
                    "Apache-2.0" -> "Apache License Version 2.0, January 2004" to "END OF TERMS AND CONDITIONS"
                    "MPL-2.0" -> "Mozilla Public License Version 2.0" to "Incompatible With Secondary Licenses\", as defined by the Mozilla Public License, v. 2.0."
                    // The one of LibYuv, which camera-core has inside: its owner stands in it, so it is the text of that part alone.
                    "BSD-3-Clause" -> { assertEquals("androidx.camera:camera-core", part.id); "Copyright 2011 The LibYuv Project Authors. All rights reserved." to "EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE." }
                    else -> error("${part.id}: say here how $licence begins and ends")
                }
                assertTrue("${part.id}: $licence", part.texts.map(::flat).any { it.startsWith(begins) && ends in it })
            }
        }
    }

    /** What reads the pairing code, and what came along with it. */
    @Test fun theCameraIsNamedWithAllItsTerms() {
        val core = parts.single { it.id == "androidx.camera:camera-core" }
        assertEquals("Apache-2.0, BSD-3-Clause" to 2, core.licence to core.texts.size)
        for (id in listOf("androidx.camera:camera-camera2", "androidx.camera:camera-lifecycle", "com.google.zxing:core")) assertEquals(id, "Apache-2.0", parts.single { it.id == id }.licence)
    }

    /** The list of domains in OkHttp is not OkHttp's own. */
    @Test fun whatLiesInAPartOfAnotherIsNamedToo() {
        val list = parts.single { it.name == "Public Suffix List" }
        assertEquals("MPL-2.0", list.licence)
        assertEquals("https://publicsuffix.org/list/", list.from)
    }

    @Test fun aNarrowGlassChangesNoWord() {
        for (text in parts.flatMap { it.texts }.distinct()) assertEquals(flat(text), flat(paragraphs(text).joinToString(" ")))
        assertEquals(listOf("Title\nShort line", "a line that was broken because the page had an end there, and that goes on"),
            paragraphs("\n  Title\n  Short line\n\n   a line that was broken because the page had an end there, and\n   that goes on\n"))
    }

    @Test fun aPersonReadsTheTermsAndComesBackToTheSamePlace() {
        show()
        screen.onNodeWithText("Hive-Z carries the work of others. These are their names and their terms, in their own words.").assertExists()
        val okhttp = parts.single { it.id.startsWith("com.squareup.okhttp3:") && it.licence == "Apache-2.0" }
        fun row() = screen.onNode(hasText(okhttp.name) and hasText("${okhttp.version} · Apache-2.0"))
        row().performScrollTo().performClick()
        screen.onNodeWithText(okhttp.id).assertIsDisplayed()
        val shown = paragraphs(okhttp.texts.first())
        for (words in listOf(shown.first(), shown.last())) screen.onNodeWithText(words).performScrollTo().assertIsDisplayed()
        screen.onNodeWithContentDescription("Back").performScrollTo().performClick()
        row().assertIsDisplayed()
        assertEquals("the list, not the settings", 0, closed)
        screen.onNodeWithContentDescription("Back").performScrollTo().performClick()
        screen.runOnIdle { assertEquals(1, closed) }
    }

    /** The drops at both ends of what is marked are windows of their own. A screen reader has no finger that stays, so it has an action. */
    @Test @Config(shadows = [NoMagnifier::class]) fun theWordsOfALicenceCanBeMarkedAndCopied() {
        show()
        val part = parts.single { it.name == "Public Suffix List" }
        screen.onNodeWithText(part.name).performScrollTo().performClick()
        val words = paragraphs(part.texts.single()).last()
        val last = screen.onNodeWithText(words).performScrollTo()
        assertEquals("nothing is marked", 0, screen.onAllNodes(isPopup()).fetchSemanticsNodes().size)
        last.performTouchInput { longClick() }
        assertTrue("a word is marked", screen.onAllNodes(isPopup()).fetchSemanticsNodes().isNotEmpty())
        val copy = last.fetchSemanticsNode().config[SemanticsActions.CustomActions].single()
        assertEquals("Copy", copy.label)
        screen.runOnUiThread { assertTrue(copy.action()) }
        assertEquals(words, screen.activity.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString())
    }

    /** In Turkish the sentence is Turkish, and the terms stay in the language of those who gave them. */
    @Test @Config(qualifiers = "tr-rTR-w320dp-h640dp", fontScale = 2f) fun inLargeLettersOnASmallGlassNothingIsCutOff() {
        show()
        screen.isWhole("Kovan-Z başkalarının emeğini de taşıyor. Adları ve koşulları, kendi sözleriyle burada.", lines = 9)
        val row = screen.onNode(hasText("Public Suffix List")).performScrollTo()
        assertEquals(2, row.fetchSemanticsNode().config[SemanticsProperties.Text].size)
        row.performClick()
        screen.isWhole("Public Suffix List", lines = 3)
        screen.isWhole(paragraphs(parts.single { it.name == "Public Suffix List" }.texts.single()).last(), lines = 40)
    }
}
