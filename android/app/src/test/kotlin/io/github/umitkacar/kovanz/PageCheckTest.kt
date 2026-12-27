package io.github.umitkacar.kovanz

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The measure itself: it finds each fault once, and nothing on a page that has none. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h800dp-notnight-xhdpi")
class PageCheckTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()
    private val check by lazy { PageCheck(screen) }

    private fun wrongWith(isPage: Boolean = true, content: @Composable () -> Unit): List<String> {
        screen.setContent { Column(Modifier.fillMaxSize().background(Color.White)) { Text("Page", Modifier.semantics { heading() }, Color.Black, fontSize = 28.sp, fontWeight = FontWeight.Bold); content() } }
        check.look("x", isPage)
        return check.wrong.map { "$it" }
    }

    @Composable private fun Place(name: String?, modifier: Modifier = Modifier, dp: Int = 48, role: Role? = Role.Button) = Box(modifier.size(dp.dp).clickable(role = role) {}.semantics { if (name != null) contentDescription = name })

    @Test fun aGoodPageHasNothing() {
        assertEquals(emptyList<String>(), wrongWith {
            Row { Place("Back"); Place("Search") }
            Column(Modifier.height(200.dp).verticalScroll(rememberScrollState())) { for (n in 1..20) Text("Line $n", color = Color.Black) }
            Text("Read", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Color.Black)
            // Android gives it the room that is missing, and nobody else stands there.
            Place("Alone", Modifier.padding(20.dp), dp = 40)
        })
        assertTrue("the way through it was read", check.steps >= 3)
        assertTrue("to its foot", check.texts > 20)
    }

    @Test fun aPlaceThatIsTooSmall() = assertEquals(
        listOf("x: SMALL: 30 x 30, beside \"One\": Two", "x: SMALL: 30 x 30, beside \"Two\": One"), wrongWith { Row(Modifier.padding(20.dp)) { Place("One", dp = 30); Place("Two", dp = 30) } })

    @Test fun aPlaceWithoutANameOrARole() {
        val wrong = wrongWith { Place(null); Place("Sort", role = null) }
        assertEquals(wrong.toString(), 2, wrong.size)
        assertTrue(wrong.toString(), wrong[0].startsWith("x: NO_NAME: ") && wrong[1] == "x: NO_ROLE: Sort")
    }

    @Test fun twoPlacesOfOneName() = assertEquals(listOf("x: SAME_NAME: 2 places: More"), wrongWith { Place("More"); Place("More") })

    @Test fun paleWords() = assertEquals(listOf("x: PALE: 2.1 of 4.5: a part of it", "x: PALE: 2.8 of 4.5: small"), wrongWith {
        Text("small", color = Color(0xFF999999))
        // Three times as light as its ground is enough for large ones.
        Text("large", Modifier.semantics { heading() }, Color(0xFF8C8C8C), fontSize = 24.sp)
        Text(buildAnnotatedString { append("a part "); pushStyle(SpanStyle(Color(0xFFB5B5B5))); append("of it") }, color = Color.Black)
    })

    /** What a search has found: letters in the colour of the page, on a mark. */
    @Test fun markedWords() = assertEquals(listOf("x: PALE: 1.9 of 4.5: a pale mark", "x: PALE: 2.8 of 4.5: beside a mark"), wrongWith {
        @Composable fun Marked(before: String, found: String, mark: Color, tone: Color = Color.Black) =
            Text(buildAnnotatedString { append(before); pushStyle(SpanStyle(Color.White, background = mark)); append(found) }, color = tone)
        Marked("web-", "shop", Color(0xFF8A5200))
        Marked("", "logs", Color(0xFF8A5200))
        Marked("a pale ", "mark", Color(0xFFBBBBBB))
        Marked("beside a ", "mark", Color(0xFF8A5200), Color(0xFF999999))
    })

    /** The most frequent colour of such a place is that of the thick letters. */
    @Test fun aGroundThatGoesFromOneColourToAnother() {
        val ground = Modifier.background(Brush.verticalGradient(listOf(Color(0xFFF5A624), Color(0xFFDE8F14)))).padding(8.dp)
        val wrong = wrongWith {
            Text("Allow", ground.semantics { heading() }, Color(0xFF291A08), fontSize = 60.sp, fontWeight = FontWeight.Black)
            Text("lost", ground, Color(0xFFEA9A1C), fontSize = 60.sp)
        }
        assertTrue(wrong.toString(), wrong.single().run { startsWith("x: PALE: 1.") && endsWith(": lost") })
    }

    @Test fun aPageThatStandsAtItsFoot() = assertEquals(listOf("x: PALE: 2.8 of 4.5: Line 1"), wrongWith {
        Column(Modifier.height(200.dp).verticalScroll(rememberScrollState(100_000))) { for (n in 1..20) Text("Line $n", color = if (n == 1) Color(0xFF999999) else Color.Black) }
    })

    @Test fun aPageThatIsPaleAsAWhole() {
        val wrong = wrongWith { Text("Behind a veil", Modifier.alpha(0.3f), Color.Black, fontSize = 17.sp) }
        assertTrue(wrong.toString(), wrong.single().run { startsWith("x: PALE: ") && endsWith("as drawn: Behind a veil") })
    }

    @Test fun aSignThatLightsUpAndIsHardlySeen() {
        var frame by mutableStateOf<Color?>(null)
        screen.setContent { Box(Modifier.fillMaxSize().background(Color.White)) { Box(Modifier.testTag("place").size(80.dp).then(frame?.let { Modifier.border(3.dp, it) } ?: Modifier)) } }
        val check = PageCheck(screen)
        val place = screen.onNodeWithTag("place")
        check.lights("dark", place) { frame = Color(0xFF8A5200) }
        check.lights("same", place) { }
        frame = null
        check.lights("pale", place) { frame = Color(0xFFBBBBBB) }
        assertEquals(listOf("same: PALE: nothing lights up", "pale: PALE: 1.9 of 3.0: what lights up"), check.wrong.map { "$it" })
    }

    @Test fun wordsThatAreCutOrHidden() = assertEquals(listOf("x: HIDDEN: under the edge", "x: CUT: This does not stand here whole at all"), wrongWith {
        Text("This does not stand here whole at all", Modifier.width(80.dp), Color.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.height(10.dp).clipToBounds()) { Text("under the edge", Modifier.requiredHeight(40.dp), Color.Black) }
    })

    /** The keys of the terminal: a text that looks for the size that fits. Only where the smallest one is too large is it cut. */
    @Test @Config(fontScale = 2f) fun wordsThatChooseTheirSize() = assertEquals(listOf("x: CUT: control"), wrongWith {
        @Composable fun Key(words: String, least: TextUnit) = Box(Modifier.width(40.dp)) { BasicText(words, softWrap = false, maxLines = 1, autoSize = TextAutoSize.StepBased(least, 14.sp, 0.5.sp)) }
        Key("ctrl", 5.sp)
        Key("control", 13.sp)
    })

    @Test fun wordsOverWords() = assertEquals(listOf("x: OVERLAID: \"below\" and \"above\""), wrongWith { Box { Text("below", color = Color.Black); Text("above", color = Color.Black) } })

    @Test fun aReaderWhoGoesUpwards() {
        val wrong = wrongWith { Column(Modifier.semantics { isTraversalGroup = true }) { Text("first", Modifier.semantics { traversalIndex = 1f }, Color.Black); Text("last", color = Color.Black) } }
        assertEquals(listOf("x: ORDER: upwards: \"last\", then \"first\""), wrong)
    }

    /** A way that is meant is known by the parts that it joins, and another one on the same page is not. */
    @Test fun aWayUpwardsSaysFromWhichPartToWhich() {
        val wrong = wrongWith { Column(Modifier.semantics { isTraversalGroup = true }) {
            Box(Modifier.testTag("rows").semantics { isTraversalGroup = true; traversalIndex = 1f }) { Text("a row", color = Color.Black) }
            Box(Modifier.testTag("bar").semantics { isTraversalGroup = true }) { Text("a state", color = Color.Black) }
        } }
        assertEquals(listOf("x: ORDER: upwards: \"a state\", then \"a row\" (bar to rows)"), wrong)
    }

    // ---- one page over another. What is wholly covered is not laid on the glass (Under), so all of these are places where it is.

    @Composable private fun Beneath(above: Color) = Box {
        Under(true, isSeen = true) { Column { Text("Allow", color = Color.Black); Text("Not now", color = Color(0xFF999999)) } }
        Box(Modifier.size(300.dp).background(above)) { Text("What lies above", Modifier.padding(top = 100.dp), Color.Black) }
    }

    @Test fun whatLiesUnderAnotherPageIsNoPartOfThisOne() = assertEquals(emptyList<String>(), wrongWith { Beneath(Color.White) })

    /** With large letters on both there is something of the page above in the place of nearly every letter below. */
    @Test fun aPageFullOfLargeLettersCoversOneThatIsFullOfThem() = assertEquals(emptyList<String>(), wrongWith {
        Box {
            Under(true, isSeen = true) { Column { for (n in 1..6) Text("Allow this", color = Color.Black, fontSize = 44.sp) } }
            Column(Modifier.fillMaxSize().background(Color.White).padding(top = 10.dp)) { for (n in 1..9) Text("MWMWMW", color = Color.Black, fontSize = 40.sp) }
        }
    })

    /** Nobody hears them, and they can be seen: so they are looked at like all others. */
    @Test fun whatShinesThroughIsAPartOfThisOne() = assertEquals(
        listOf("x: HIDDEN: it can be seen and is not read out: Allow", "x: HIDDEN: it can be seen and is not read out: Not now", "x: PALE: 2.8 of 4.5: Not now"), wrongWith { Beneath(Color.Transparent) })

    /** A letter through which something shines is as good a mark as a full one. */
    @Test fun lettersThatLetSomethingThroughAreSeenToo() = assertEquals(listOf("x: HIDDEN: it can be seen and is not read out: Half there"), wrongWith {
        Under(true, isSeen = true) { Text("Half there", color = Color(0xCC000000), fontSize = 17.sp) }
    })

    /** The cells of the comb: one sentence for the ear, and three words for the eye. */
    @Test fun wordsThatAreSaidInAnotherWayAreStillSeen() = assertEquals(listOf("x: PALE: 2.8 of 4.5: at rest"), wrongWith {
        Column(Modifier.clearAndSetSemantics { contentDescription = "builder, at rest" }) { Text("builder", color = Color.Black); Text("at rest", color = Color(0xFF999999)) }
        Text("said beside it", color = Color.Black)
        Column(Modifier.clearAndSetSemantics {}) { Text("said beside it", color = Color.Black) }
    })

    @Composable private fun Asks() = Column(Modifier.background(Color.White).padding(20.dp)) { Text("Shall it end?", color = Color.Black); Text("It stays ended.", color = Color(0xFF999999)) }

    /** The page behind is black. Whoever takes its picture for that of the question finds both of them wrong, or none. */
    @Test fun aQuestionHasAGroundOfItsOwn() = assertEquals(listOf("x: PALE: 2.8 of 4.5: It stays ended."), wrongWith(isPage = false) { Box(Modifier.fillMaxSize().background(Color.Black)); Dialog({}) { Asks() } })
    @Test fun aMenuHasAGroundOfItsOwn() = assertEquals(listOf("x: PALE: 2.8 of 4.5: It stays ended."), wrongWith(isPage = false) { Box(Modifier.fillMaxSize().background(Color.Black)) { Popup { Asks() } } })

    // ---- what floats over a list

    private fun withAWayToTheEnd(room: Int) = wrongWith {
        Box(Modifier.height(200.dp)) {
            Column(Modifier.height(200.dp).verticalScroll(rememberScrollState())) { for (n in 1..20) Text("Line $n", color = Color.Black); Spacer(Modifier.height(room.dp)) }
            Box(Modifier.align(Alignment.BottomStart).size(120.dp, 48.dp).background(Color.Black).clickable(role = Role.Button) {}, Alignment.CenterStart) { Text("Latest", color = Color.White) }
        }
    }

    @Test fun whatFloatsOverAListLetsEachLineGo() = assertEquals(emptyList<String>(), withAWayToTheEnd(room = 60))

    @Test fun whatFloatsOverTheLastLineForGood() {
        val wrong = withAWayToTheEnd(room = 0)
        assertTrue(wrong.toString(), "x: OVERLAID: \"Line 19\" and \"Latest\"" in wrong && "x: PALE: 1.0 of 4.5: Line 20" in wrong && wrong.none { "Line 1\"" in it || it.endsWith(": Line 1") })
    }

    // ---- a field and the words that say what belongs into it

    @Composable private fun Field(text: String, isHintAlwaysThere: Boolean) = BasicTextField(text, {}, Modifier.size(200.dp, 48.dp).semantics { contentDescription = "Your message" }) { field ->
        Box { if (text.isEmpty() || isHintAlwaysThere) Text("Write to her", color = Color.Black); field() }
    }

    @Test fun anEmptyFieldLiesOverNothing() = assertEquals(emptyList<String>(), wrongWith { Field("", isHintAlwaysThere = false) })
    @Test fun aHintThatStaysUnderWhatIsWritten() = assertEquals(1, wrongWith { Field("Write to me", isHintAlwaysThere = true) }.count { it.startsWith("x: OVERLAID: ") })

    @Test fun headingsThatAreNone() = assertEquals(listOf("x: HEADING: looks like one and is none: Songs"), wrongWith { Text("Songs", color = Color.Black, fontSize = 20.sp, fontWeight = FontWeight.Bold) })

    @Test fun whatSpeaksWithEverySecond() {
        val wrong = wrongWith {
            var seconds by remember { mutableIntStateOf(0) }
            LaunchedEffect(Unit) { while (true) { delay(1_000); seconds++ } }
            Text("$seconds s", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Color.Black)
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) { Text("Sent", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Color.Black) }
        }
        assertTrue(wrong.toString(), "x: SPOKEN: by two at once: Sent" in wrong && wrong.any { it.startsWith("x: SPOKEN: again with every second") })
    }
}
