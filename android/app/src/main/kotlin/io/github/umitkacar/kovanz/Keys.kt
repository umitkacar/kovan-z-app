package io.github.umitkacar.kovanz

import android.content.Context
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import androidx.activity.OnBackPressedDispatcher
import androidx.annotation.StringRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch

/** From a keyboard that is attached. Android numbers such devices from 0 on; what an app or the keyboard on the glass sends has no device. */
internal val KeyEvent.isReal: Boolean get() = deviceId >= 0 && flags and KeyEvent.FLAG_SOFT_KEYBOARD == 0

/**
 * Enter of a real keyboard is the button beside this field, and never a line: [press] decides whether there is something to do. With
 * Shift it makes a line, and on the glass always, for there is no other way to one. A key that is held counts once. Tab goes on to what
 * stands behind the field: a message needs no tab, and nobody who goes by keys would come there otherwise.
 *
 * Not a composable: that would keep the first [press] as long as the next one is equal, and two references to one function inside a
 * function are equal, whatever each of them has seen.
 */
internal fun Modifier.pressesWithEnter(focus: FocusManager, press: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    val key = event.nativeKeyEvent
    if (!key.isReal || !key.hasNoModifiers()) return@onPreviewKeyEvent false
    val isPress = key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0
    when (key.keyCode) {
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> if (isPress) press()
        KeyEvent.KEYCODE_TAB -> if (isPress) focus.moveFocus(FocusDirection.Next)
        else -> return@onPreviewKeyEvent false
    }
    true
}

/** What Ctrl and a key do. [code] and [words]: the key, and what stands about it in Android's own list of keys. */
internal enum class Command(val code: Int, @param:StringRes val words: Int) {
    HIVE(KeyEvent.KEYCODE_1, R.string.hive), INBOX(KeyEvent.KEYCODE_2, R.string.tab_inbox), SETTINGS(KeyEvent.KEYCODE_3, R.string.settings),
    NEW_TASK(KeyEvent.KEYCODE_N, R.string.new_task), SEARCH(KeyEvent.KEYCODE_F, R.string.search), NEXT(KeyEvent.KEYCODE_J, R.string.round_next);

    /** One of the three at the bottom of the hive. */
    val isPlace: Boolean get() = this == HIVE || this == INBOX || this == SETTINGS
}

private const val WITH_SHIFT = KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON

/** Her terminal takes every other key that has Ctrl. With Shift too these three lead to the places from there, and from every page. */
internal val KeyEvent.leadsOut: Boolean get() = isReal && hasModifiers(WITH_SHIFT) && Command.entries.any { it.isPlace && it.code == keyCode }

/**
 * The keys of a real keyboard that belong to no field. A page says what they do while it is there ([OnCommand]), and the window asks
 * here for a key that nobody took: a field and her terminal come first.
 */
internal class Commands {
    class Place(val command: Command) {
        var isOn = false
        /** Null: here the key does nothing, and nobody under this page gets it. */
        var act: (() -> Unit)? = null
    }

    private val places = mutableListOf<Place>()
    /** Android asks for its list outside of every page. So the words of the app are kept here, in its own language. */
    var texts: Context? = null

    fun add(place: Place) { places += place }
    fun remove(place: Place) { places -= place }
    /** The page that came last counts, as with the way back. */
    private fun of(command: Command): (() -> Unit)? = places.lastOrNull { it.command == command && it.isOn }?.act

    fun down(key: KeyEvent): Boolean {
        if (!key.isReal) return false
        // Taken in every case. Else Android makes a Back of it, and the first page would leave the app.
        if (key.isEscape) { if (key.repeatCount == 0) key.startTracking(); return true }
        if (key.repeatCount != 0 || !key.hasModifiers(KeyEvent.META_CTRL_ON) && !key.leadsOut) return false
        val act = Command.entries.firstOrNull { it.code == key.keyCode }?.let(::of) ?: return false
        act()
        return true
    }

    /** Escape goes back when it is let go, and only when it went down here too: her terminal may have had it before. */
    fun up(key: KeyEvent, ways: OnBackPressedDispatcher): Boolean {
        if (!key.isReal || !key.isEscape || !key.isTracking) return false
        if (!key.isCanceled && ways.hasEnabledCallbacks()) ways.onBackPressed()
        return true
    }

    /** What can be done now, for Android's list (Meta and /). */
    fun list(): KeyboardShortcutGroup? {
        val texts = texts ?: return null
        fun key(@StringRes words: Int, code: Int, with: Int = 0) = KeyboardShortcutInfo(texts.getString(words), code, with)
        val always = listOf(key(R.string.send, KeyEvent.KEYCODE_ENTER), key(R.string.new_line, KeyEvent.KEYCODE_ENTER, KeyEvent.META_SHIFT_ON), key(R.string.back, KeyEvent.KEYCODE_ESCAPE))
        return KeyboardShortcutGroup(texts.getString(R.string.app_name), always + Command.entries.filter { of(it) != null }.flatMap {
            listOfNotNull(key(it.words, it.code, KeyEvent.META_CTRL_ON), if (it.isPlace) key(it.words, it.code, WITH_SHIFT) else null)
        })
    }

    private val KeyEvent.isEscape: Boolean get() = keyCode == KeyEvent.KEYCODE_ESCAPE && hasNoModifiers()
}

internal val LocalCommands = staticCompositionLocalOf<Commands?> { null }

/** What [command] does while this page is there and nothing lies over it. A null [act] holds the key back. Call it before what the page draws: a page on top comes later and counts first. */
@Composable
internal fun OnCommand(command: Command, isOn: Boolean = true, act: (() -> Unit)?) {
    val all = LocalCommands.current ?: return
    val isUnder = LocalIsUnder.current
    val place = remember { Commands.Place(command) }
    DisposableEffect(all) { all.add(place); onDispose { all.remove(place) } }
    SideEffect { place.isOn = isOn && !isUnder; place.act = act }
}

/** For all pages of the window. */
@Composable
internal fun WithCommands(all: Commands, content: @Composable () -> Unit) {
    val texts = LocalContext.current
    SideEffect { all.texts = texts }
    CompositionLocalProvider(LocalCommands provides all, content = content)
}

/** The talk under a field: it turns its pages while the hands stay in the field. */
class PageKeys {
    /** 1 is towards the newest. Null: there is nothing to turn. */
    var turn: ((way: Int) -> Unit)? = null
}

/** A list in which nothing can be pressed: nobody stands in it, so its pages are turned from the buttons beside it. */
@Composable
internal fun PageKeys.Turns(list: LazyListState) = Turns(list) { list.layoutInfo.viewportSize.height }

/** The same for a page that is drawn as a whole. */
@Composable
internal fun PageKeys.Turns(page: ScrollState) = Turns(page) { page.viewportSize }

@Composable
private fun PageKeys.Turns(what: ScrollableState, height: () -> Int) {
    val scope = rememberCoroutineScope()
    DisposableEffect(this, what) {
        // A little of the page before stays, to read on from.
        val mine: (Int) -> Unit = { way -> scope.launch { what.scrollBy(way * 0.85f * height()) } }
        turn = mine
        onDispose { if (turn === mine) turn = null }
    }
}

/** Page Up and Page Down turn the pages of the talk, from the field too. */
internal fun Modifier.turnsPages(pages: PageKeys): Modifier = onPreviewKeyEvent { event ->
    val key = event.nativeKeyEvent
    val way = when (key.keyCode) { KeyEvent.KEYCODE_PAGE_UP -> -1; KeyEvent.KEYCODE_PAGE_DOWN -> 1; else -> return@onPreviewKeyEvent false }
    val turn = pages.turn
    if (turn == null || !key.hasNoModifiers()) return@onPreviewKeyEvent false
    if (key.action == KeyEvent.ACTION_DOWN) turn(way)
    true
}
