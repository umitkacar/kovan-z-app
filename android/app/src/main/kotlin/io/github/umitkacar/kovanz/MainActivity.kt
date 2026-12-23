package io.github.umitkacar.kovanz

import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import android.view.ContextThemeWrapper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.util.Locale
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { InTheLanguageOfTheTexts { HiveTheme { SampleHiveApp() } } }
    }
}

/**
 * On a phone in a language the app does not have the texts are English. Then English also decides about one and many, about
 * the digits and about the side where reading begins, not the phone's language.
 */
@Composable
internal fun InTheLanguageOfTheTexts(content: @Composable () -> Unit) {
    val phone = LocalContext.current
    val settings = LocalConfiguration.current
    val language = stringResource(R.string.language)
    if (settings.locales[0].language == language) return content()
    val context = remember(phone, settings, language) {
        // Still leads to the activity: who starts something or asks for a permission needs it.
        ContextThemeWrapper(phone, R.style.Hive).apply { applyOverrideConfiguration(Configuration(settings).apply { setLocale(Locale.forLanguageTag(language)) }) }
    }
    CompositionLocalProvider(
        LocalContext provides context,
        LocalConfiguration provides context.resources.configuration,
        LocalLayoutDirection provides LayoutDirection.Ltr,
        content = content,
    )
}

/** The app before a computer is connected: the sample hive, which goes on with its work while somebody looks. */
@Composable
private fun SampleHiveApp() {
    val assets = LocalContext.current.assets
    val hive = remember { SampleHive.read(assets.open(SampleHive.FILE).use { it.reader().readText() }) }
    val start = rememberSaveable { SystemClock.elapsedRealtime() }
    var seconds by remember { mutableLongStateOf((SystemClock.elapsedRealtime() - start) / 1000) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(start, lifecycle) {
        // Awake only when something changes, and never again after the last change. Who comes back sees the hive of now.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                seconds = (SystemClock.elapsedRealtime() - start) / 1000
                val next = hive.nextChangeAfter(seconds) ?: break
                delay(start + next * 1000 - SystemClock.elapsedRealtime())
            }
        }
    }
    HiveScreen(hive, seconds)
}
