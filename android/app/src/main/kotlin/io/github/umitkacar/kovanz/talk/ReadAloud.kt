package io.github.umitkacar.kovanz.talk

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import java.util.Locale

/**
 * The voice of one talk. It is silent as soon as the page goes, the app is left or the phone is locked, and when she [asks]: an answer
 * that is read into a room after the person has gone is a leak. [isReading] tells the hive to be quiet.
 */
@Composable
fun rememberTalkVoice(asks: Boolean, isReading: (Boolean) -> Unit, mouth: (Context) -> Mouth = ::PhoneMouth): TalkVoice {
    val context = LocalContext.current
    val tells by rememberUpdatedState(isReading)
    val voice = remember(context) { TalkVoice(mouth(context), { what, language -> context.lookWords(what, language) }, { tells(it) }) }
    DisposableEffect(voice) { onDispose(voice::close) }
    // Also when something only lies over the app: nobody hears her words behind it.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { voice.stop() }
    LaunchedEffect(asks) { if (asks) voice.stop() }
    return voice
}

/** In the language of the answer and not in that of the app: the voice of the answer says it. */
private fun Context.lookWords(what: Spoken, language: SpokenText.Language): String =
    createConfigurationContext(Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(language.tag)) }).getString(if (what == Spoken.Table) R.string.table_is_on_the_screen else R.string.code_is_on_the_screen)

/** Under her newest words. [item]: their place in the talk. */
@Composable
fun ReadAloudButton(voice: TalkVoice, item: String, text: String, asks: Boolean, modifier: Modifier = Modifier, /** Whoever speaks stops: she would hear herself. */ begins: () -> Unit = {}) {
    val language = if (stringResource(R.string.language) == "tr") SpokenText.Language.TURKISH else SpokenText.Language.ENGLISH
    val isReading = voice.reading == item
    Column(modifier) {
        Press(if (isReading) R.drawable.ic_stop else R.drawable.ic_sound, if (isReading) R.string.stop_reading else R.string.read_aloud) { begins(); voice.press(item, text, language, mayRead = !asks) }
        val why = if (voice.isWithoutVoice == item) R.string.no_voice_without_the_net else if (voice.isRefused == item) R.string.cannot_read_now else null
        if (why != null) Text(stringResource(why), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, LocalPalette.current.textSecondary, fontSize = 13.sp)
    }
}

/** Above the text field as long as anything is read: the words may have left the glass, or newer ones came. */
@Composable
fun ReadingNote(voice: TalkVoice) {
    if (voice.reading == null) return
    Box(Modifier.fillMaxWidth().background(LocalPalette.current.accent.copy(alpha = 0.14f)), Alignment.Center) { Press(R.drawable.ic_stop, R.string.stop_reading, voice::stop) }
}

@Composable
private fun Press(sign: Int, @StringRes words: Int, run: () -> Unit) {
    val honey = LocalPalette.current.honey
    Row(Modifier.clickable(role = Role.Button, onClick = run).heightIn(48.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Icon(painterResource(sign), null, Modifier.size(18.dp), honey)
        Text(stringResource(words), color = honey, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}
