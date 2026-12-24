package io.github.umitkacar.kovanz.alerts

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.joy.Page
import io.github.umitkacar.kovanz.joy.Section
import io.github.umitkacar.kovanz.joy.Toggle
import io.github.umitkacar.kovanz.link.ComputerLine
import io.github.umitkacar.kovanz.link.HoneyButton
import io.github.umitkacar.kovanz.link.withCode

/** Whether the phone listens to the open computer while the app is closed, and what that means. Nothing is asked before the person wants it. */
@Composable
internal fun AlertsPage(alerts: AlertSwitch, close: () -> Unit) = Page(R.string.alerts, close) {
    val colors = LocalPalette.current
    val phone = LocalContext.current
    val manager = remember(phone) { phone.getSystemService(NotificationManager::class.java) }
    var isAllowed by remember { mutableStateOf(true) }
    var wanted by remember { mutableStateOf(false) }
    // Both can have changed while the person was in the settings of the phone.
    LifecycleResumeEffect(alerts) { isAllowed = manager.areNotificationsEnabled(); alerts.look(); onPauseOrDispose {} }
    val asks = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isYes ->
        isAllowed = isYes && manager.areNotificationsEnabled()
        wanted = !isAllowed
        if (isAllowed) alerts.turn(true)
    }
    ComputerLine(Modifier.padding(16.dp, 0.dp))
    Section(null, R.string.what_alerts_promise) {
        Toggle(R.string.tell_me_who_waits, alerts.isOn) { on ->
            wanted = false
            if (!on || manager.areNotificationsEnabled()) alerts.turn(on)
            // Before Android 13 there is no question to ask: the person has switched them off for this app.
            else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) asks.launch(Manifest.permission.POST_NOTIFICATIONS)
            else { isAllowed = false; wanted = true }
        }
    }
    // An alert that nobody can see is none, whatever the switch says.
    val word = if (!isAllowed && (wanted || alerts.isOn)) R.string.alerts_not_allowed else alerts.word
    if (word != null) Text(stringResource(word), Modifier.testTag("alerts-word").padding(16.dp, 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, colors.danger, fontSize = 15.sp)
    if (word == R.string.alerts_not_allowed) HoneyButton(stringResource(R.string.open_phone_settings)) {
        phone.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, phone.packageName))
    }
    Column(Modifier.padding(16.dp, 8.dp)) {
        for (words in listOf(R.string.alerts_name_nobody, R.string.alerts_without_errors, R.string.alerts_can_be_late, R.string.alerts_and_the_network, R.string.alerts_and_your_phone))
            Text(withCode(stringResource(words)), Modifier.padding(vertical = 6.dp), colors.textSecondary, fontSize = 15.sp, lineHeight = 21.sp)
    }
}
