package io.github.umitkacar.kovanz

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.contract.WebAddress

/**
 * What [all], each another one, are called for the ear: by the host, and two pages of one host with what stands behind it. Compose
 * finds an action by its name and takes the first of that name, so no two are ever called the same.
 */
internal fun namesOf(all: List<WebAddress>): List<String> {
    val short = all.map { one -> if (all.count { it.host == one.host } > 1) one.shown.substringAfter("://") else one.host }
    val names = all.zip(short) { one, name -> if (short.count { it == name } > 1) one.shown else name }
    return if (names.distinct().size == names.size) names else all.map { it.shown }
}

/** Asks before a page is opened. An agent writes the words around an address, so the person sees the whole of it, and whose it is. */
@Composable
fun OpensAddress(address: WebAddress, done: () -> Unit) {
    val colors = LocalPalette.current
    val web = LocalUriHandler.current
    val phone = LocalContext.current
    @Composable fun Choice(words: Int, act: () -> Unit) = TextButton(act) { Text(stringResource(words), color = colors.honey) }
    AlertDialog(
        onDismissRequest = done,
        // On a phone without a browser the question stays, and the address can still be copied.
        confirmButton = { LateYes({ if (runCatching { web.openUri(address.shown) }.isSuccess) done() }, address) { Text(stringResource(R.string.open_in_the_browser), color = colors.honey) } },
        dismissButton = {
            Choice(R.string.copy_the_address) { phone.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, address.shown)); done() }
            Choice(R.string.cancel, done)
        },
        title = { Text(stringResource(R.string.open_host, address.host), fontSize = 20.sp) },
        text = {
            NoForeignWindows()
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Text(address.shown, Modifier.testTag("address"), fontSize = 15.sp)
                if (address.isOnTheComputer) Text(stringResource(R.string.page_is_on_the_computer), fontSize = 15.sp)
                else if (address.isOpenToOthers) Text(stringResource(R.string.page_is_not_encrypted), fontSize = 15.sp)
            }
        },
        containerColor = colors.background, titleContentColor = colors.textPrimary, textContentColor = colors.textSecondary,
    )
}
