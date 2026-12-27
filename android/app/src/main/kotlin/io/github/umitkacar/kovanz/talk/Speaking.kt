package io.github.umitkacar.kovanz.talk

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.talk.TalkEar.Phase
import io.github.umitkacar.kovanz.talk.TalkEar.Trouble
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * As long as the app runs. With the right given the phone was asked once more and could still not say whether it understands the
 * language: nobody is sent into the same sentence twice.
 */
internal object AskedInVain { var isSo by mutableStateOf(false) }

/** Android gives the answer to its question a moment before the page is in front again. */
private const val BACK_IN_FRONT_MS = 1_000L

/** The microphone of one page. [speak] is null where the phone does not understand the language of the app by itself: there is no button then. */
internal class Speaking(val ear: TalkEar, val speak: (() -> Unit)?)

/**
 * Speaking on the page of one agent. It ends as soon as the page goes, the app is left, she asks or something lies over the talk
 * ([mayStay] is false), and nothing that was said for her reaches the field of another one. [draft] and [write] are her field,
 * and [draft] tells what stands there now.
 */
@Composable
internal fun rememberSpeaking(mayStay: Boolean, draft: () -> String, write: (String) -> Unit, isListening: (Boolean) -> Unit, begins: () -> Unit, phoneEar: (Context) -> Ear): Speaking {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val tells by rememberUpdatedState(isListening)
    val writes by rememberUpdatedState(write)
    val fields by rememberUpdatedState(draft)
    val language = if (stringResource(R.string.language) == "tr") "tr-TR" else "en-US"
    val hears = remember(context) { phoneEar(context) }
    var hearing by remember(hears, language) { mutableStateOf<Hearing?>(null) }
    // A phone that has said yes once is not doubted for one silence.
    val hearsNow by rememberUpdatedState<(Hearing) -> Unit>({ if (it != Hearing.CANNOT_SAY) hearing = it else if (hearing != Hearing.YES) AskedInVain.isSo = true })
    val ear = remember(hears) { TalkEar(hears, scope, { tells(it) }, { hearsNow(it) }, isInFront = { lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }) }
    var question by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    val asking = rememberLauncherForActivityResult(RequestPermission()) { question?.complete(it); question = null }
    var explains by remember { mutableStateOf(false) }

    DisposableEffect(ear) { onDispose { ear.stop() } }
    // Only which languages the phone has. Nothing is heard by it, and nothing is loaded.
    DisposableEffect(hears, language) {
        var isHere = true
        hears.asks(language) { if (isHere) hearing = it }
        onDispose { isHere = false; hears.leave() }
    }
    // The question of Android for the microphone lies over the app too: that one is waited for. Whoever is asked still and is not in front when the phone answers is not heard.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { if (ear.phase != Phase.ASKING) ear.stop() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { ear.stop(); explains = false }
    LaunchedEffect(mayStay) { if (!mayStay) { ear.stop(); explains = false } }
    // The person writes: their hand comes first. The field of now is held against the words of now: two words may come within one drawing.
    LaunchedEffect(draft()) { if (ear.phase == Phase.LISTENING || ear.phase == Phase.ENDING) if (fields() != ear.draft) ear.stop() }

    fun isAllowed() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    suspend fun androidAsks(): Boolean {
        val may = CompletableDeferred<Boolean>().also { question = it; asking.launch(Manifest.permission.RECORD_AUDIO) }.await()
        withTimeoutOrNull(BACK_IN_FRONT_MS) { lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) } }
        return may
    }
    fun start() {
        begins()
        ear.start({ fields() }, language, { isAllowed() || androidAsks() }) { writes(it) }
    }
    if (explains) BeforeAndroidAsks(hearing == Hearing.CANNOT_SAY, { explains = false }) { explains = false; start() }
    ear.trouble?.let { why -> NotHeard(why) { ear.trouble = null } }
    // Some phones answer only an app that has the right already. There the button stands, and the phone is asked again after the yes.
    val has = hearing == Hearing.YES || hearing == Hearing.CANNOT_SAY && !AskedInVain.isSo
    return Speaking(ear, if (!has) null else ({
        when {
            ear.phase != Phase.OFF -> ear.finish()
            isAllowed() -> start()
            else -> explains = true
        }
    }))
}

/** In the field, between the words and the arrow. */
@Composable
internal fun EarButton(phase: Phase, tap: () -> Unit) {
    val colors = LocalPalette.current
    val listens = phase == Phase.LISTENING
    val isOn = listens || phase == Phase.OFF
    val words = stringResource(if (listens) R.string.stop_listening else R.string.speak_a_message)
    Box(Modifier.testTag("ear").padding(2.dp).size(48.dp).clip(CircleShape).clickable(isOn, role = Role.Button, onClick = tap).semantics { contentDescription = words }, Alignment.Center) {
        Icon(painterResource(if (listens) R.drawable.ic_stop else R.drawable.ic_microphone), null, Modifier.size(22.dp).alpha(if (isOn) 1f else 0.4f), if (listens) colors.honey else colors.textSecondary)
    }
}

/** Above the field as long as the microphone is open: nobody should have to wonder. */
@Composable
internal fun ListeningNote() = Row(
    Modifier.testTag("listening").fillMaxWidth().background(LocalPalette.current.accent.copy(alpha = 0.14f)).heightIn(44.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
) {
    Icon(painterResource(R.drawable.ic_microphone), null, Modifier.size(18.dp), LocalPalette.current.honey)
    Text(stringResource(R.string.listening), color = LocalPalette.current.honey, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
}

/** The first touch: what is done with the voice is said before Android asks for the microphone, and a no here asks nothing. [isUnsure]: nobody gives the right for a promise. */
@Composable
private fun BeforeAndroidAsks(isUnsure: Boolean, close: () -> Unit, go: () -> Unit) {
    val words = listOfNotNull(R.string.only_the_one_called_on_device, R.string.the_words_wait_in_the_field, R.string.only_then_the_phone_can_say.takeIf { isUnsure }).map { stringResource(it) }
    Said(R.string.speak_a_message, words.joinToString(" "), close, R.string.go_on to go, R.string.cancel)
}

/** Why nothing is heard, said once. */
@Composable
private fun NotHeard(why: Trouble, close: () -> Unit) {
    val context = LocalContext.current
    val words = when (why) {
        Trouble.NOT_ALLOWED -> R.string.microphone_not_allowed
        Trouble.NO_LANGUAGE -> R.string.phone_does_not_know_the_language
        Trouble.NOT_READY -> R.string.cannot_listen_now
        Trouble.NO_SOUND -> R.string.microphone_not_opened
    }
    fun settings() = context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
    Said(R.string.speaking_not_possible_now, stringResource(words), close, if (why == Trouble.NOT_ALLOWED) R.string.open_the_settings to { close(); settings() } else null, R.string.ok)
}

@Composable
private fun Said(@StringRes title: Int, words: String, close: () -> Unit, way: Pair<Int, () -> Unit>?, @StringRes no: Int) {
    val colors = LocalPalette.current
    @Composable fun Press(@StringRes word: Int, run: () -> Unit) = TextButton(run) { Text(stringResource(word), color = colors.honey) }
    AlertDialog(
        onDismissRequest = close, confirmButton = { if (way != null) Press(way.first, way.second) else Press(no, close) }, dismissButton = if (way == null) null else ({ Press(no, close) }),
        // With large letters on a small glass the end of it is reached with the finger, and not cut off.
        title = { Text(stringResource(title), fontSize = 20.sp) }, text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(words, fontSize = 15.sp) } },
        containerColor = colors.background, titleContentColor = colors.textPrimary, textContentColor = colors.textSecondary,
    )
}
