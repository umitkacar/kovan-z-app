package io.github.umitkacar.kovanz

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.LifecycleOwner
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.alerts.AlertSwitch
import io.github.umitkacar.kovanz.alerts.AlertsPage
import io.github.umitkacar.kovanz.alerts.Listening
import io.github.umitkacar.kovanz.board.BoardPage
import io.github.umitkacar.kovanz.board.BoardRoom
import io.github.umitkacar.kovanz.board.BoardWay
import io.github.umitkacar.kovanz.board.ListRead
import io.github.umitkacar.kovanz.contract.Board
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.ComputerCheck
import io.github.umitkacar.kovanz.contract.Feed
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.joy.DoorPage
import io.github.umitkacar.kovanz.joy.LocalSounds
import io.github.umitkacar.kovanz.joy.Owner
import io.github.umitkacar.kovanz.joy.SoundChoosing
import io.github.umitkacar.kovanz.joy.SoundStore
import io.github.umitkacar.kovanz.joy.UnreadPage
import io.github.umitkacar.kovanz.joy.WrittenDown
import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.Answer
import io.github.umitkacar.kovanz.link.Computers
import io.github.umitkacar.kovanz.link.ComputersPage
import io.github.umitkacar.kovanz.link.ConnectionCheck
import io.github.umitkacar.kovanz.link.ConnectionReport
import io.github.umitkacar.kovanz.link.Eye
import io.github.umitkacar.kovanz.link.Glance
import io.github.umitkacar.kovanz.link.IntroducePage
import io.github.umitkacar.kovanz.link.IntroductionRoom
import io.github.umitkacar.kovanz.link.Leaving
import io.github.umitkacar.kovanz.link.Notice
import io.github.umitkacar.kovanz.link.NoticeCard
import io.github.umitkacar.kovanz.link.OffTheList
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.link.SoftKeys
import io.github.umitkacar.kovanz.link.WithScanner
import io.github.umitkacar.kovanz.link.id
import io.github.umitkacar.kovanz.settings.AppLanguage
import io.github.umitkacar.kovanz.settings.CheckPage
import io.github.umitkacar.kovanz.settings.ConnectionPage
import io.github.umitkacar.kovanz.settings.DoorOffer
import io.github.umitkacar.kovanz.settings.Settings
import io.github.umitkacar.kovanz.settings.SettingsPages
import io.github.umitkacar.kovanz.settings.SettingsStore
import io.github.umitkacar.kovanz.share.SharePage
import io.github.umitkacar.kovanz.share.Shared
import java.io.File
import kotlinx.coroutines.MainScope
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The pages that the sample has not, because they belong to a computer: measured as those of the sample are ([EveryPageTest]). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EveryPageOfAComputerTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private val check by lazy { PageCheck(phone) }
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val notReached = mutableListOf<String>()
    /** Each with its reason. The rule of the check stays as it is. */
    private val onPurpose = emptyList<OnPurpose>()

    private fun reply(name: String) = JSONObject(File(System.getProperty("kovanz.contract")!!).resolve("$name.json").readText()).getJSONObject("reply").let { Reply.read(it.getInt("status"), it.getJSONObject("body").toString().toByteArray()) }
    private val reading = HiveReading().read(Session.all(reply("agents")), 1797801049282)
    private fun computer(n: Int) = PairedComputer(listOf(Address("192.0.2.$n", 7443)), "%064x".format(n), "0123456789abcdef", "computer $n", "key-$n")
    private val speaker = WrittenDown()

    private var shown by mutableStateOf<Pair<String, @Composable () -> Unit>?>(null)
    private fun page(name: String, isPage: Boolean = true, way: () -> Unit = {}, content: @Composable () -> Unit) {
        try {
            phone.runOnUiThread { shown = name to content }
            phone.waitForIdle()
            way()
            check.look(name, isPage)
        } catch (e: Throwable) { notReached += "$name: ${e.toString().lineSequence().first().take(300)}" }
    }
    private fun press(words: String) { phone.onAllNodes((hasText(words) or hasContentDescription(words)) and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick); phone.waitForIdle() }
    private fun say(words: Int) = phone.activity.getString(words)

    private fun settings() {
        val store = SettingsStore(app)
        val settings = Settings(store.chosen) { store.chosen = it }
        val sounds = SoundStore(app)
        val choosing = SoundChoosing(speaker.sounds, sounds.choice, { sounds.choice = it }, { _, _ -> })
        val owner = object : Owner { override val asksOnAPageOfItsOwn = false; override fun ask(answer: (Boolean) -> Unit) {} }
        page("the settings with a computer") { SettingsPages(computer(1), reading, true, settings, owner, choosing, {}, AppLanguage.PHONE, {}, {}, {}, count = 3, computers = {}) }
        page("the connection") { ConnectionPage(computer(1), reading, {}, {}, openCheck = {}) }
        page("the question about the door", isPage = false) { DoorOffer {} }
    }

    private fun check() {
        val ways = listOf(ConnectionReport.Way(Address("192.0.2.20", 8765), answers = true, isUsed = true), ConnectionReport.Way(Address("100.64.0.7", 8765), answers = false, isUsed = false))
        fun report(state: ComputerCheck.State) = ConnectionReport(ways, ConnectionReport.Word.Checks(ComputerCheck.Subject.entries.map { ComputerCheck(it, state) }, "kovan 1.2"))
        val good = ConnectionCheck(MainScope()) { report(ComputerCheck.State.OK) }
        val bad = ConnectionCheck(MainScope()) { report(ComputerCheck.State.OFF) }
        page("the check, all in order") { CheckPage(good) {} }
        page("the check, nothing in order") { CheckPage(bad) {} }
    }

    private fun computers() {
        val all = (1..3).map(::computer)
        val glances = mapOf(all[0].id to Glance.Answers(0), all[1].id to Glance.Answers(2), all[2].id to Glance.Silent)
        page("the computers") { ComputersPage(all, all.associate { it.id to it.name }, all[0].id, glances, {}, {}, { _, _ -> }, {}, {}, {}, listOf("studio")) }
        page("before one is taken away", isPage = false) { Leaving("computer 2", true, {}, {}) }
        for ((name, phase) in listOf("an introduction" to IntroductionRoom.Phase.Idle, "an introduction on its way" to IntroductionRoom.Phase.Calls, "an introduction that is done" to IntroductionRoom.Phase.Done(all[1]), "an introduction that failed" to IntroductionRoom.Phase.Failed(IntroductionRoom.Failure.NoAnswer)))
            page(name) { IntroducePage(phase, "studio", "computer 1", { it.name }, {}, {}, {}) {} }
        page("off its list", isPage = false) { OffTheList({}) {} }
        page("a notice", isPage = false) { NoticeCard(Notice(R.string.nobody_waits_any_more)) {} }
    }

    private fun alerts() {
        val switch = AlertSwitch("key-1", Listening(app.getSharedPreferences("listens", Context.MODE_PRIVATE), SoftKeys(), Computers(app)), MainScope(), { call -> Answer(200, (if (call.path == Call.passes().path) PASSED else """{"version":2,"listens":true}""").toByteArray()) }) {}
        fun isRead() = phone.waitUntil(20_000) { switch.passed.all.size == 2 }
        page("the alerts", way = ::isRead) { AlertsPage(switch) {} }
        page("before the alerts of another phone end", isPage = false, way = { isRead(); press(phone.activity.getString(R.string.end_the_alerts_of, "garden-pc")) }) { AlertsPage(switch) {} }
    }

    private fun board() {
        val room = BoardRoom(object : BoardWay {
            override suspend fun board(): ListRead<Board> = ListRead.Page(Board.of(reply("board")))
            override suspend fun feed(after: String?, before: String?): ListRead<Feed> = Feed.of(reply("feed")).let { ListRead.Page(if (after == null) it else it.copy(messages = emptyList())) }
        })
        fun isRead() = phone.waitUntil(20_000) { room.boardPhase != BoardRoom.Phase.STARTING && room.feedPhase != BoardRoom.Phase.STARTING }
        page("the board", way = ::isRead) { BoardPage(room, reading) {} }
        page("the messages of the board", way = { isRead(); press(say(R.string.messages)) }) { BoardPage(room, reading) {} }
    }

    private fun others() {
        page("what another app hands over") { SharePage(Shared("Look at this address: https://example.com/a-page"), "computer 1", reading, null, {}, { _, _, _ -> }, {}) }
        page("the closed door") { DoorPage(false) {} }
        page("a pairing that cannot be read") { UnreadPage(true) {} }
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val eye = object : Eye {
            override fun open(owner: LifecycleOwner, seen: (String) -> Unit, broken: () -> Unit) {}
            override fun close() {}
            @Composable override fun Picture(modifier: Modifier) = Box(modifier)
        }
        page("the camera", way = { press(say(R.string.scan_code)); phone.waitUntil(20_000) { phone.onAllNodesWithTag("camera").fetchSemanticsNodes().isNotEmpty() } }) { WithScanner(true, {}, { eye }) { button -> Column { button() } } }
    }

    private fun walk() {
        phone.setContent {
            InTheLanguageOfTheTexts { HiveTheme(isSystemInDarkTheme()) { CompositionLocalProvider(LocalSounds provides speaker.sounds) {
                Box(Modifier.fillMaxSize().background(LocalPalette.current.background)) { shown?.let { (name, content) -> key(name) { content() } } }
            } } }
        }
        settings(); check(); computers(); alerts(); board(); others()
        check.isRight(onPurpose, notReached, texts = 100, steps = 100)
    }

    private companion object {
        /** One of another phone, and one of this one. */
        const val PASSED = """{"version":2,"passes_for":[{"id":"0123456789abcdef","name":"garden-pc","phone":"Bee's iPhone","mine":false},{"id":"123456789abcdef0","name":"shelf","phone":"My iPhone","mine":true}]}"""
    }

    @Test @Config(qualifiers = "en-rUS-w400dp-h800dp-notnight-xhdpi") fun byDay() = walk()
    @Test @Config(qualifiers = "en-rUS-w400dp-h800dp-night-xhdpi") fun byNight() = walk()
    @Test @Config(qualifiers = "en-rUS-w400dp-h800dp-notnight-xhdpi", fontScale = 2f) fun withTheLargestLetters() = walk()
    @Test @Config(qualifiers = "tr-rTR-w400dp-h800dp-night-xhdpi", fontScale = 2f) fun withTheLargestLettersInTurkish() = walk()
}
