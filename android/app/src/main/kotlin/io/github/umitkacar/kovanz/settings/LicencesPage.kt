package io.github.umitkacar.kovanz.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.joy.Page
import io.github.umitkacar.kovanz.joy.Section
import io.github.umitkacar.kovanz.talk.canBeCopied
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Something in the package that others made. [texts] are its terms, word for word. */
internal class Part(val name: String, /** What a build calls it. */ val id: String, val version: String, val licence: String, /** Where it comes from. */ val from: String, val texts: List<String>)

/** What the build wrote down (the task Licences in build.gradle.kts). */
internal fun partsOf(written: String): List<Part> {
    val all = JSONObject(written)
    val texts = all.getJSONArray("texts")
    val parts = all.getJSONArray("parts")
    return (0 until parts.length()).map(parts::getJSONObject).map { part ->
        val numbers = part.getJSONArray("texts")
        Part(part.getString("name"), part.getString("id"), part.getString("version"), part.getString("licence"), part.getString("from"), (0 until numbers.length()).map { texts.getString(numbers.getInt(it)) })
    }
}

/**
 * The paragraphs of a licence for a narrow glass. Its lines were broken for a wide one: a long line goes on in the next, a short one
 * ends where it ends. No word is changed.
 */
internal fun paragraphs(text: String): List<String> = text.split(Regex("""\n[ \t\r]*\n""")).map { paragraph ->
    val lines = paragraph.lines().map(String::trim).filter(String::isNotEmpty)
    lines.foldIndexed("") { i, all, line -> if (i == 0) line else all + (if (lines[i - 1].length > 55) " " else "\n") + line }
}.filter(String::isNotEmpty)

/** Whose work is in the app, and on what terms. Nothing here asks the net. */
@Composable
internal fun LicencesPage(close: () -> Unit) {
    val context = LocalContext.current
    val parts by produceState(emptyList<Part>()) { value = withContext(Dispatchers.IO) { partsOf(context.assets.open("licences.json").bufferedReader().use { it.readText() }) } }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val part = parts.firstOrNull { it.name + it.id == open }
    // Whoever comes back from the terms stands where they were in the list.
    val places = rememberSaveableStateHolder()
    if (part != null) Terms(part) { open = null }
    else places.SaveableStateProvider("list") { Parts(parts, { open = it.name + it.id }, close) }
}

@Composable
private fun Parts(parts: List<Part>, open: (Part) -> Unit, close: () -> Unit) = Page(R.string.open_source_licences, close) {
    val colors = LocalPalette.current
    Text(stringResource(R.string.the_work_of_others), Modifier.padding(16.dp, 8.dp), colors.textSecondary, fontSize = 15.sp, lineHeight = 21.sp)
    if (parts.isNotEmpty()) Section(null, null) {
        for (part in parts) Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { open(part) }.heightIn(56.dp).padding(16.dp, 10.dp), Arrangement.spacedBy(2.dp)) {
            Text(part.name, color = colors.textPrimary, fontSize = 17.sp)
            Text("${part.version} · ${part.licence}", color = colors.textSecondary, fontSize = 13.sp)
        }
    }
}

@Composable
private fun Terms(part: Part, close: () -> Unit) = Page(R.string.open_source_licences, close) { SelectionContainer { Column {
    val colors = LocalPalette.current
    Column(Modifier.padding(16.dp, 8.dp), Arrangement.spacedBy(4.dp)) {
        Text(part.name, Modifier.semantics { heading() }, colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        for (line in listOf("${part.version} · ${part.licence}", part.id, part.from)) if (line.isNotEmpty()) Text(line, color = colors.textSecondary, fontSize = 13.sp)
    }
    // The terms are English in every language of the app: a screen reader must read them so.
    val english = TextStyle(localeList = LocaleList("en"))
    for (text in part.texts) Section(null, null) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) { for (words in paragraphs(text)) Text(words, Modifier.canBeCopied(words), colors.textPrimary, fontSize = 13.sp, lineHeight = 19.sp, style = english) }
    }
} } }
