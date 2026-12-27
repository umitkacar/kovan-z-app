package io.github.umitkacar.kovanz.alerts

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.umitkacar.kovanz.AskingWindow
import io.github.umitkacar.kovanz.LateYes
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.QuestionText
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.WhenLeft
import io.github.umitkacar.kovanz.hourText
import io.github.umitkacar.kovanz.joy.Page
import io.github.umitkacar.kovanz.joy.Section
import io.github.umitkacar.kovanz.joy.Toggle
import io.github.umitkacar.kovanz.link.ComputerLine
import io.github.umitkacar.kovanz.link.HoneyButton
import io.github.umitkacar.kovanz.link.withCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** Whether the phone listens to the open computer while the app is closed, and what that means. Nothing is asked before the person wants it. */
@Composable
internal fun AlertsPage(alerts: AlertSwitch, close: () -> Unit) = Page(R.string.alerts, close) {
    val colors = LocalPalette.current
    val phone = LocalContext.current
    val manager = remember(phone) { phone.getSystemService(NotificationManager::class.java) }
    var heldUp by remember { mutableStateOf<HeldUp?>(null) }
    var wanted by remember { mutableStateOf(false) }
    // It can have changed while the person was in the settings of the phone.
    LifecycleResumeEffect(alerts) { heldUp = HeldUp.now(phone); alerts.look(); alerts.passed.read(); onPauseOrDispose {} }
    val asks = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isYes ->
        val isAllowed = isYes && manager.areNotificationsEnabled()
        heldUp = if (isAllowed) HeldUp.now(phone) else HeldUp.NOT_ALLOWED
        wanted = !isAllowed
        if (isAllowed) alerts.turn(true)
    }
    ComputerLine(Modifier.padding(16.dp, 0.dp))
    Section(null, R.string.what_alerts_promise) {
        // While its call is on the way it would take a tap and do nothing with it.
        Toggle(R.string.tell_me_who_waits, alerts.isOn, isFree = !alerts.isBusy) { on ->
            wanted = false
            if (!on || manager.areNotificationsEnabled()) alerts.turn(on)
            // Before Android 13 there is no question to ask: the person has switched them off for this app.
            else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) asks.launch(Manifest.permission.POST_NOTIFICATIONS)
            else { heldUp = HeldUp.NOT_ALLOWED; wanted = true }
        }
    }
    // An alert that nobody can see is none, whatever the switch says.
    val said = heldUp?.takeIf { alerts.isOn || it == HeldUp.NOT_ALLOWED && (wanted || alerts.word == it.word) }
    // Whether they are allowed the phone knows at each return, and not a word of before.
    val word = said?.word ?: alerts.word?.takeIf { it != HeldUp.NOT_ALLOWED.word }
    LifecycleResumeEffect(alerts, word) { if (word == R.string.computer_ended_alerts) alerts.isRead(); onPauseOrDispose {} }
    if (word != null) Text(stringResource(word), Modifier.testTag("alerts-word").padding(16.dp, 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, colors.danger, fontSize = 15.sp)
    if (said == HeldUp.RESTRICTED) HoneyButton(stringResource(R.string.open_phone_settings)) {
        // The battery stands on the page of the app. Some phones have no such page.
        try { phone.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", phone.packageName, null))) }
        catch (_: ActivityNotFoundException) { phone.startActivity(Intent(Settings.ACTION_SETTINGS)) }
    }
    else if (said != null) HoneyButton(stringResource(R.string.open_phone_settings)) {
        val there = if (said == HeldUp.NOT_ALLOWED) Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS) else Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID, Notices.WAITS)
        phone.startActivity(there.putExtra(Settings.EXTRA_APP_PACKAGE, phone.packageName))
    }
    SendsOn(alerts.passed)
    // While the page is open a trial comes and the computer is heard, and both would be a false comfort.
    if (alerts.isOn && heldUp != HeldUp.RESTRICTED) Trial(alerts.pairing)
    Column(Modifier.padding(16.dp, 8.dp)) {
        // Before Android 14 the notice of a service stands fast.
        val ofTheNotice = R.string.notice_can_be_wiped_away.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE }
        for (words in listOfNotNull(ofTheNotice, R.string.alerts_name_nobody, R.string.alerts_without_errors, R.string.alerts_sound_more_seldom, R.string.alerts_can_be_late, R.string.alerts_and_the_network, R.string.alerts_and_your_phone))
            Text(withCode(stringResource(words)), Modifier.padding(vertical = 6.dp), colors.textSecondary, fontSize = 15.sp, lineHeight = 21.sp)
    }
}

/** For whom this computer sends alerts on. Each end is asked about once: another phone hears nothing of it until its own page is opened. */
@Composable
private fun SendsOn(passed: PassedAlerts) {
    if (passed.all.isEmpty()) return
    val colors = LocalPalette.current
    var ending by rememberSaveable { mutableStateOf<String?>(null) }
    WhenLeft { ending = null }
    Section(R.string.sends_alerts_on_for, R.string.these_have_no_key) {
        for (one in passed.all) Row(Modifier.testTag("passed").fillMaxWidth().heightIn(56.dp).padding(start = 16.dp, end = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(2.dp)) {
                Text(one.nameBeside(passed.all), color = colors.textPrimary, fontSize = 17.sp)
                if (!one.isMine) Text(stringResource(R.string.for_another_phone, one.phone), color = colors.textSecondary, fontSize = 13.sp)
            }
            val whose = stringResource(R.string.end_the_alerts_of, one.nameBeside(passed.all))
            TextButton({ ending = one.id }, Modifier.heightIn(48.dp).semantics { contentDescription = whose }, !passed.isBusy) {
                Text(stringResource(R.string.end), Modifier.clearAndSetSemantics {}, if (passed.isBusy) colors.textSecondary else colors.danger, fontSize = 17.sp)
            }
        }
    }
    passed.word?.let { Text(stringResource(it), Modifier.testTag("passed-word").padding(16.dp, 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, colors.danger, fontSize = 15.sp) }
    passed.all.firstOrNull { it.id == ending }?.let { one ->
        AskingWindow(
            onDismissRequest = { ending = null }, title = { Text(stringResource(R.string.end_the_alerts_of_it, one.nameBeside(passed.all)), fontSize = 20.sp) },
            text = if (one.isMine) null else ({ QuestionText { Text(stringResource(R.string.they_go_to_another_phone, one.phone), fontSize = 15.sp) } }),
            yes = { LateYes({ ending = null; passed.end(one) }, one.id) { Text(stringResource(R.string.end), color = colors.danger) } },
            no = { TextButton({ ending = null }) { Text(stringResource(R.string.cancel), color = colors.textSecondary) } },
            containerColor = colors.background, titleContentColor = colors.textPrimary, textContentColor = colors.textSecondary,
        )
    }
}

/** How an alert looks and sounds on this phone. It says nothing about the computer: when that was last heard stands beside it. */
@Composable
private fun Trial(pairing: String) {
    val colors = LocalPalette.current
    val phone = LocalContext.current
    val notices = remember(phone) { Notices(phone) }
    var count by remember { mutableIntStateOf(0) }
    var word by remember { mutableStateOf<Int?>(null) }
    var heardMinutes by remember(pairing) { mutableStateOf<Long?>(null) }
    LaunchedEffect(pairing) { while (true) { heardMinutes = Listening.heardMs[pairing]?.let { (SystemClock.elapsedRealtime() - it) / 60_000 }; delay(1_000) } }
    var quietUntil by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(phone) {
        val hour = QuietHour(phone)
        while (true) { quietUntil = hour.leftMs()?.let { hourText(phone, System.currentTimeMillis() + it) }; delay(1_000) }
    }
    // The person may have allowed them in the settings meanwhile. One that is still under way began before that, too.
    LifecycleResumeEffect(pairing) { if (word != R.string.trial_is_shown) { count = 0; word = null }; onPauseOrDispose {} }
    LaunchedEffect(count) {
        if (count == 0) return@LaunchedEffect
        word = null
        notices.trial()
        // Android takes a moment to show it.
        withTimeoutOrNull(3_000) { while (!notices.showsTrial) delay(100) }
        word = if (notices.showsTrial) R.string.trial_is_shown else R.string.trial_is_not_shown
    }
    Column(Modifier.padding(16.dp, 8.dp), Arrangement.spacedBy(8.dp)) {
        HoneyButton(stringResource(R.string.send_a_trial)) { count++ }
        word?.let { Text(stringResource(it), Modifier.testTag("trial-word").semantics { liveRegion = LiveRegionMode.Polite }, if (it == R.string.trial_is_shown) colors.textPrimary else colors.danger, fontSize = 15.sp, lineHeight = 21.sp) }
        quietUntil?.let { Text(stringResource(R.string.quiet_but_for_a_trial, it), Modifier.testTag("quiet"), colors.textPrimary, fontSize = 15.sp, lineHeight = 21.sp) }
        val heard = heardMinutes
        Text(when { heard == null -> stringResource(R.string.computer_not_heard_yet); heard < 1 -> stringResource(R.string.computer_heard_now); else -> pluralStringResource(R.plurals.computer_heard_minutes, heard.toInt(), heard.toInt()) },
            Modifier.testTag("heard"), colors.textSecondary, fontSize = 15.sp, lineHeight = 21.sp)
        Text(stringResource(R.string.what_a_trial_is), color = colors.textSecondary, fontSize = 15.sp, lineHeight = 21.sp)
    }
}
