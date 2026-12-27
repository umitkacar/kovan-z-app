package io.github.umitkacar.kovanz.terminal

import android.os.SystemClock
import android.view.KeyEvent
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.onPreInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.umitkacar.kovanz.AskingWindow
import io.github.umitkacar.kovanz.LateYes
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.NoForeignWindows
import io.github.umitkacar.kovanz.NotAllowed
import io.github.umitkacar.kovanz.OpensAddress
import io.github.umitkacar.kovanz.QuestionText
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.WhenLeft
import io.github.umitkacar.kovanz.allowsOnlyInSight
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.TerminalWord
import io.github.umitkacar.kovanz.contract.WebAddress
import io.github.umitkacar.kovanz.groundToTheEdge
import io.github.umitkacar.kovanz.isFreeOfOthers
import io.github.umitkacar.kovanz.isOnItsSide
import io.github.umitkacar.kovanz.leadsOut
import io.github.umitkacar.kovanz.seesTheSightCovered
import io.github.umitkacar.kovanz.seesTheSightFree
import io.github.umitkacar.kovanz.timeText
import io.github.umitkacar.kovanz.windowHere
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** What the phone remembers about the terminal: the size of its letters, and that the price of fitting was read once. */
interface TerminalHabits {
    var letters: Float
    var knowsTheFit: Boolean
}

/**
 * The live terminal of one agent, or of a plain shell, in the colours of the computer.
 *
 * [reach] is who may type, after each reading ([OpenedPane.terminal]). Null: she is gone, no terminal is opened and none stays
 * open. [open] makes one. [tooOld]: the computer knows no live terminal, so whoever shows this page may have something older.
 * [mayAsk], asked at each key: it may answer a question, for all that anybody knows. [clicked]: a key of the bar, for its sound; true for Enter. [another] turns the page to the program that is in her place now.
 * Null: nobody else is there, and open again tries the same one.
 */
@Composable
fun TerminalPage(
    reach: Reach?, isAgent: Boolean, habits: TerminalHabits, open: () -> OpenTerminal, mayAsk: () -> Boolean, modifier: Modifier = Modifier,
    tooOld: () -> Unit = {}, another: (() -> Unit)? = null, clicked: (Boolean) -> Unit = {},
) {
    var live by remember { mutableStateOf<OpenTerminal?>(null) }
    var wasMissing by remember { mutableStateOf(false) }
    LaunchedEffect(reach) {
        if (reach == null) {
            wasMissing = live != null
            live?.close(TerminalEnd.AgentEnded)
        } else {
            if (live == null || wasMissing) { wasMissing = false; live = open() }
            live?.takesKeys = reach.canType
        }
    }
    DisposableEffect(Unit) { onDispose { live?.close() } }
    val owner = LocalLifecycleOwner.current
    // The one that was there when this was drawn: a new one gets its own watch, and is told once.
    val watched = live
    DisposableEffect(owner, watched) {
        val watch = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) watched?.show(true) else if (event == Lifecycle.Event.ON_PAUSE) watched?.show(false)
        }
        owner.lifecycle.addObserver(watch)
        onDispose { owner.lifecycle.removeObserver(watch) }
    }
    val end = (live?.phase as? OpenTerminal.Phase.Ended)?.end
    LaunchedEffect(end) { if (end == TerminalEnd.Refused(Refusal.Why.OLD_CORE)) tooOld() }
    Box(modifier.fillMaxSize().groundToTheEdge(Ink.paper, hasLightSigns = !isOnItsSide()).background(Ink.paper)) { live?.let { Opened(it, reach, isAgent, habits, mayAsk, clicked, another) } }
}

@Composable
private fun Opened(live: OpenTerminal, reach: Reach?, isAgent: Boolean, habits: TerminalHabits, mayAsk: () -> Boolean, clicked: (Boolean) -> Unit, another: (() -> Unit)?) {
    val state = remember { GlassState(habits.letters) }
    val isOnItsSide = isOnItsSide()
    val canType = reach?.canType == true
    val isLive = live.phase == OpenTerminal.Phase.Live
    var control by remember { mutableStateOf(ControlKey.UP) }
    /** Counted up for each time that the keyboard shall open. */
    var opened by remember { mutableIntStateOf(0) }
    var openings by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    val stands = remember { MutableInteractionSource() }
    val isTyping = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val now by rememberUpdatedState(live)
    /** Another app's window lay over ours at the last touch. A question can be answered here with a key as well as on its card. A turn of the phone is no touch. */
    var isCovered by rememberSaveable { mutableStateOf(false) }
    /** Why a key of the bar did not take a key of a real keyboard. */
    var held by remember { mutableStateOf<NotAllowed?>(null) }
    /** A key was held back. Then the next ones are too, until somebody touches the page: half a line would be worse than none, also when the phone was turned meanwhile. */
    var isHolding by rememberSaveable { mutableStateOf(false) }
    // It must not stand in the way of what an end has to say.
    LaunchedEffect(live.phase) { held = null }
    /**
     * A phone that is turned makes this page and her line anew. Whoever was typing types on: the keyboard opens again as soon as the new line
     * takes keys. Whoever had closed it reads, and what a covered touch has closed stays closed. Where she may ask something by then, a letter
     * could be an answer that nobody meant: there a touch opens it.
     */
    var typesOn by rememberSaveable(stateSaver = behindATurn) { mutableStateOf(false) }
    /** The phone's keyboard is a window of its own and does not look for others. So it opens only in sight, and a covered touch closes it, also one that would open behind a turn. */
    fun covered() { isCovered = true; opened = 0; typesOn = false }
    val inSight = Modifier.allowsOnlyInSight { if (it == NotAllowed.COVERED) covered() else held = it }
    var asked by remember { mutableStateOf<WebAddress?>(null) }
    asked?.let { OpensAddress(it) { asked = null } }
    if (canType) NoForeignWindows()
    val window = windowHere()
    /**
     * Where another app could lie over the page, a key does not say whether one does. So it answers no question there, as it presses
     * no button that allows ([ChosenByKey]). What stays are the way out and the arrows, which only move the
     * mark, and only with nothing held: what a program makes of Shift and an arrow, nobody knows.
     */
    fun answersUnseen(key: KeyEvent) = !(key.keyCode in harmless && key.hasNoModifiers()) && window?.isFreeOfOthers != true && (isHolding || mayAsk())
    fun isHeldBack(key: KeyEvent): Boolean {
        // Shift alone is no answer, and the volume is none of hers.
        if (!canType || !isLive || key.leadsOut || KeyEvent.isModifierKey(key.keyCode) || key.isSystem || !answersUnseen(key)) return false
        if (key.action == KeyEvent.ACTION_DOWN) { held = NotAllowed.ONLY_BY_TOUCH; isHolding = true }
        return true
    }
    val keys = remember(state) {
        object : KeyTaker {
            private fun gone() = state.follow(now.glass?.sight)
            override fun typed(text: String) { now.type(text, control.isDown); control = control.used(); gone() }
            override fun pasted(text: String) { now.paste(text); gone() }
            override fun pressed(key: TerminalKey) { now.press(key); gone() }
        }
    }
    fun keyboard(isWanted: Boolean) {
        if (isWanted) { focus.requestFocus(); openings += 1; opened = openings } else opened = 0
    }
    val types by rememberUpdatedState(opened != 0 && isTyping)
    // The first word is that of a page on which nothing is open yet.
    LaunchedEffect(Unit) { snapshotFlow { types }.drop(1).collect { typesOn = it } }
    val isOver = live.phase is OpenTerminal.Phase.Ended && !live.isTryingAgain
    // Who may not type gets no keyboard, also when that changes while it is open.
    LaunchedEffect(canType, isLive, isOver) {
        if (!canType || !isLive) { opened = 0; control = ControlKey.UP } else if (typesOn) { if (mayAsk()) typesOn = false else keyboard(true) }
        // A line that the person opens later begins without it.
        if (!canType || isOver) typesOn = false
    }

    val picture = stringResource(R.string.picture_of_the_terminal)
    Column(Modifier.fillMaxSize().seesTheSightFree { isCovered = false; held = null; isHolding = false }) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            TerminalCanvas(
                live, state,
                // A picture from before is seen as one.
                // The ring lies in the room around her lines: on them it would hide the first letter of each. On its side the picture needs that room.
                Modifier.fillMaxSize().seesTheSightCovered { if (canType) covered() }.indication(stands, LocalPalette.current.marks(RectangleShape)).then(if (isOnItsSide) Modifier.padding(top = 4.dp) else Modifier.padding(8.dp, 4.dp))
                    .alpha(if (live.phase == OpenTerminal.Phase.Opening || live.isTryingAgain) 0.45f else if (live.isOld) OLD else 1f)
                    .focusRequester(focus)
                    // The keyboard app gets a real key before the page does, and may send it on as a text. Nobody asks a text whether it answers.
                    .onPreInterceptKeyBeforeSoftKeyboard { isHeldBack(it.nativeKeyEvent) }
                    .onPreviewKeyEvent { event ->
                        val key = event.nativeKeyEvent
                        when {
                            !canType || !isLive || key.leadsOut -> false
                            // The last touch has told of the other window, and a real keyboard cannot. To leave stays free.
                            isCovered && key.keyCode != KeyEvent.KEYCODE_ESCAPE -> !key.isSystem
                            isHeldBack(key) -> true
                            else -> key.action == KeyEvent.ACTION_DOWN && keys.take(key) { now.type(it, control = true); state.follow(now.glass?.sight) }
                        }
                    }
                    .terminalKeyboard(opened, keys).focusable(interactionSource = stands).semantics { contentDescription = picture },
                showsAllColumns = isOnItsSide, tapped = { if (canType && isLive && !isCovered) keyboard(true) },
                lettersChanged = { if (!isOnItsSide) habits.letters = it }, inSight = inSight, openAddress = { asked = it },
            )
            if (live.canFit && canType && isLive) FitButton(live, habits, inSight, Modifier.align(Alignment.BottomEnd))
            TerminalNotice(live, isAgent, if (isCovered) NotAllowed.COVERED else held, another, Modifier.align(Alignment.TopCenter))
        }
        if (canType) {
            CompositionLocalProvider(LocalFreed provides { held = null; isHolding = false }) {
                KeyBar(inSight, isLive, isOnItsSide, control, isTyping, { control = control.tapped(); clicked(false) }, { keyboard(!isTyping); clicked(false) },
                    { text -> live.type(text); state.follow(live.glass?.sight); clicked(false) }) { key -> keys.pressed(key); clicked(key == TerminalKey.ENTER) }
            }
        } else if (reach != null && !isOnItsSide) Watching(reach.refusal)
    }
}

/** A turn takes a moment. Whoever comes back later, through the door or to an app that Android had ended, opens the keyboard with a touch. */
private val behindATurn = Saver<Boolean, Long>({ if (it) SystemClock.elapsedRealtime() else null }, { SystemClock.elapsedRealtime() - it in 0..TURN_MS })
private const val TURN_MS = 5_000L

/** Whoever hears the page touches nothing that the page could see. What a screen reader presses in the bar frees the held keys, as a touch does. */
private val LocalFreed = staticCompositionLocalOf<() -> Unit> { {} }

private val harmless = setOf(KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)

@Composable
private fun Watching(why: Refusal.Why?) = Row(
    Modifier.fillMaxWidth().groundToTheEdge(Ink.bar).background(Ink.bar).padding(horizontal = 16.dp, vertical = 7.dp).semantics(mergeDescendants = true) {},
    Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
) {
    Icon(painterResource(R.drawable.ic_eye), null, Modifier.size(16.dp), Ink.cursor)
    Text(
        stringResource(when (why) {
            Refusal.Why.SPLIT -> R.string.watching_split
            Refusal.Why.MANAGED -> R.string.watching_managed
            Refusal.Why.OLD_CORE -> R.string.watching_old_core
            else -> R.string.watching_only
        }),
        color = Ink.text.copy(alpha = 0.8f), fontSize = 13.sp,
    )
}

/** Her line is over and she may go on without us. The last picture of one who has ended is hers for good. */
private val OpenTerminal.isOld: Boolean get() = !isTryingAgain && (phase as? OpenTerminal.Phase.Ended)?.end.let { it != null && it != TerminalEnd.AgentEnded }
/** So much of the light is left to an old picture. It can still be read. */
private const val OLD = 0.65f

/** What is to be said over the picture. The picture under it stays. */
@Composable
private fun TerminalNotice(live: OpenTerminal, isAgent: Boolean, held: NotAllowed?, another: (() -> Unit)?, modifier: Modifier) {
    val phase = live.phase
    val text = if (held != null) stringResource(held.words) else when (phase) {
        OpenTerminal.Phase.Opening -> stringResource(if (live.isTryingAgain) R.string.line_broke_again else R.string.opening_her_terminal)
        OpenTerminal.Phase.Live -> when {
            live.droppedKeys -> stringResource(R.string.keys_not_sent)
            else -> when (live.fitRefusal) {
                TerminalWord.FitWhy.CHANGED -> stringResource(R.string.fit_changed)
                TerminalWord.FitWhy.SPLIT -> stringResource(R.string.fit_split)
                null -> null
                else -> stringResource(R.string.fit_refused)
            }
        }
        is OpenTerminal.Phase.Ended -> if (live.isTryingAgain) stringResource(R.string.line_broke_again) else when (phase.end) {
            TerminalEnd.Lost -> stringResource(if (live.glass == null) R.string.line_broke_before_a_picture else R.string.line_is_broken)
            TerminalEnd.AgentEnded -> stringResource(if (isAgent && !live.isShell) R.string.her_last_picture else R.string.its_last_picture)
            TerminalEnd.Changed -> stringResource(R.string.window_has_changed)
            TerminalEnd.Late -> stringResource(R.string.key_too_late)
            is TerminalEnd.NotCertain -> stringResource(R.string.screen_not_certain)
            TerminalEnd.TakenOff -> stringResource(R.string.phone_taken_off)
            TerminalEnd.Refused(Refusal.Why.OLD_CORE) -> stringResource(R.string.terminal_needs_newer)
            TerminalEnd.Closed, is TerminalEnd.Refused -> stringResource(R.string.terminal_closed)
        }
    } ?: return
    Row(
        modifier.padding(8.dp).background(Ink.bar, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        if (held == null && (phase == OpenTerminal.Phase.Opening || live.isTryingAgain)) CircularProgressIndicator(Modifier.size(18.dp), Ink.cursor, strokeWidth = 2.dp)
        Column(Modifier.weight(1f, fill = false), Arrangement.spacedBy(2.dp)) {
            Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Ink.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            if (held == null && live.isOld && live.glass != null) live.readAtMs?.let {
                Text(stringResource(R.string.last_reading_from, timeText(it, withSeconds = true)), Modifier.testTag("read-at"), color = Ink.text.copy(alpha = 0.8f), fontSize = 13.sp)
            }
        }
        if (held != null) return@Row
        if (phase is OpenTerminal.Phase.Ended && !live.isTryingAgain) {
            // Where the computer does not let this phone in, another program changes nothing.
            val turns = another.takeIf { phase.end !is TerminalEnd.Refused && phase.end != TerminalEnd.TakenOff }
            if (turns != null || live.canOpenAgain) Do(stringResource(R.string.open_again), turns ?: live::again)
        }
        if (phase == OpenTerminal.Phase.Live) Do(stringResource(R.string.terminal_ok), live::forgetNotices)
    }
}

@Composable
private fun Do(name: String, done: () -> Unit) = Box(
    Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = done).heightIn(min = 48.dp).widthIn(min = 48.dp), contentAlignment = Alignment.Center,
) { Text(name, color = Ink.cursor, fontSize = 13.sp, fontWeight = FontWeight.Bold) }

/** Her window in the size of the glass, near the thumb. It changes something on the computer, so the first time it says what, and
 *  it is never done without the tap. */
@Composable
private fun FitButton(live: OpenTerminal, habits: TerminalHabits, inSight: Modifier, modifier: Modifier) {
    var asks by rememberSaveable { mutableStateOf(false) }
    val name = stringResource(if (live.isFitted) R.string.fit_back else R.string.fit_to_phone)
    Box(
        modifier.padding(4.dp).size(48.dp).clip(CircleShape).then(inSight).clickable(role = Role.Button) {
            if (live.isFitted) live.fitToPhone(false) else if (habits.knowsTheFit) live.fitToPhone(true) else asks = true
        }.semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(36.dp).background((if (live.isFitted) Ink.cursor else Ink.key).copy(alpha = 0.92f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(if (live.isFitted) R.drawable.ic_unfit else R.drawable.ic_fit), null, Modifier.size(18.dp), if (live.isFitted) Ink.paper else Ink.text)
        }
    }
    WhenLeft { asks = false }
    if (asks) AskingWindow(
        onDismissRequest = { asks = false }, containerColor = Ink.bar, titleContentColor = Ink.text, textContentColor = Ink.text,
        title = { Text(stringResource(R.string.fit_question), fontSize = 20.sp) }, text = { NoForeignWindows(); QuestionText { Text(stringResource(R.string.fit_explained)) } },
        yes = { LateYes({ asks = false; habits.knowsTheFit = true; live.fitToPhone(true) }, modifier = inSight) { Text(stringResource(R.string.fit_to_phone), color = Ink.cursor) } },
        no = { TextButton({ asks = false }) { Text(stringResource(R.string.cancel), color = Ink.text) } },
    )
}

/** The keys that an answer needs and the ones that the phone's keyboard does not have. All of them are on the glass at once, also
 *  without the keyboard: a person who has to push the bar aside first does not know what is there. */
@Composable
private fun KeyBar(
    inSight: Modifier, isLive: Boolean, isOnItsSide: Boolean, control: ControlKey, isTyping: Boolean, tapControl: () -> Unit, tapKeyboard: () -> Unit, type: (String) -> Unit, press: (TerminalKey) -> Unit,
) {
    val arrows = @Composable { row: RowScope, key: TerminalKey ->
        val (name, turn) = when (key) {
            TerminalKey.UP -> R.string.key_up to 180f
            TerminalKey.LEFT -> R.string.key_left to 90f
            TerminalKey.RIGHT -> R.string.key_right to 270f
            else -> R.string.key_down to 0f
        }
        row.Key(inSight, stringResource(name), isLive, picture = R.drawable.ic_down, turned = turn, repeats = true) { press(key) }
    }
    val escape = @Composable { row: RowScope -> row.Key(Modifier, stringResource(R.string.key_escape), isLive, "esc") { press(TerminalKey.ESCAPE) } }
    val tabs = @Composable { row: RowScope ->
        row.Key(inSight, stringResource(R.string.key_tab), isLive, "tab") { press(TerminalKey.TAB) }
        row.Key(inSight, stringResource(R.string.key_back_tab), isLive, "\u21e7tab") { press(TerminalKey.BACK_TAB) }
        row.Key(
            inSight, stringResource(R.string.key_control), isLive, "ctrl", isOn = control.isDown, isUnderlined = control == ControlKey.LOCKED,
            state = stringResource(when (control) { ControlKey.UP -> R.string.control_off; ControlKey.ONCE -> R.string.control_once; ControlKey.LOCKED -> R.string.control_locked }),
            tapped = tapControl,
        )
    }
    val numbers = @Composable { row: RowScope ->
        for ((sign, name) in listOf("1" to R.string.key_one, "2" to R.string.key_two, "3" to R.string.key_three)) row.Key(inSight, stringResource(name), isLive, sign) { type(sign) }
    }
    val enter = @Composable { row: RowScope, places: Float -> row.Key(inSight, stringResource(R.string.key_enter), isLive, picture = R.drawable.ic_enter, places = places) { press(TerminalKey.ENTER) } }
    val keyboard = @Composable { row: RowScope ->
        row.Key(inSight, stringResource(if (isTyping) R.string.close_the_keyboard else R.string.open_the_keyboard), isLive, isOn = isTyping,
            picture = if (isTyping) R.drawable.ic_keyboard_close else R.drawable.ic_keyboard, tapped = tapKeyboard)
    }
    BoxWithConstraints(Modifier.fillMaxWidth().groundToTheEdge(Ink.bar).background(Ink.bar).padding(horizontal = 8.dp, vertical = 6.dp)) {
        /** Whether so many keys have room beside each other, each with its word in letters that can be read. */
        fun fits(keys: Int) = maxWidth >= LEAST_KEY * keys + BETWEEN * (keys - 1)
        val beside = Arrangement.spacedBy(BETWEEN)
        Column(verticalArrangement = beside) {
            if (isOnItsSide && fits(13)) Row(horizontalArrangement = beside) {
                escape(this); tabs(this); numbers(this)
                arrows(this, TerminalKey.LEFT); arrows(this, TerminalKey.UP); arrows(this, TerminalKey.DOWN); arrows(this, TerminalKey.RIGHT)
                enter(this, 1f); keyboard(this)
            } else if (fits(7)) {
                Row(horizontalArrangement = beside) { escape(this); numbers(this); arrows(this, TerminalKey.UP); enter(this, 2f) }
                Row(horizontalArrangement = beside) {
                    tabs(this); arrows(this, TerminalKey.LEFT); arrows(this, TerminalKey.DOWN); arrows(this, TerminalKey.RIGHT); keyboard(this)
                }
            } else {
                // The app has a narrow part of the glass beside another one.
                Row(horizontalArrangement = beside) { escape(this); tabs(this); keyboard(this) }
                Row(horizontalArrangement = beside) { numbers(this); arrows(this, TerminalKey.UP); enter(this, 1f) }
                Row(horizontalArrangement = beside) { arrows(this, TerminalKey.LEFT); arrows(this, TerminalKey.DOWN); arrows(this, TerminalKey.RIGHT) }
            }
        }
    }
}

private val BETWEEN = 5.dp
/** Four letters of eleven and the edges of their key. */
private val LEAST_KEY = 36.dp

/** One key; [inSight] where it can answer or type, and not for esc, as the no of a question. An arrow that is held goes on by itself; the others are pressed when the finger leaves them, so it can still go away. */
@Composable
private fun RowScope.Key(
    inSight: Modifier, name: String, isLive: Boolean, label: String? = null, @DrawableRes picture: Int = 0, turned: Float = 0f, isOn: Boolean = false, isUnderlined: Boolean = false,
    state: String? = null, places: Float = 1f, repeats: Boolean = false, tapped: () -> Unit,
) {
    val press by rememberUpdatedState(tapped)
    val freed = LocalFreed.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val colour = (if (isOn) Ink.paper else Ink.text).copy(alpha = if (isLive) 1f else 0.4f)
    Box(
        Modifier.weight(places).heightIn(min = 48.dp).clip(RoundedCornerShape(9.dp)).background(if (isOn) Ink.cursor else Ink.key).then(inSight)
            .then(when {
                !isLive -> Modifier
                repeats -> Modifier.pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown().consume()
                        val holding = scope.launch { press(); delay(400); while (true) { press(); delay(80) } }
                        try { waitForUpOrCancellation() } finally { holding.cancel() }
                    }
                }
                else -> Modifier.clickable { press() }
            })
            .clearAndSetSemantics {
                contentDescription = name
                role = Role.Button
                state?.let { stateDescription = it }
                // Not in the click above: a real key comes by there, and would free the keys by itself.
                if (isLive) onClick { freed(); press(); true } else disabled()
            }
            .padding(horizontal = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        // The bar has a fixed number of places: very large letters would push keys off the glass, so they end at the edge of their key.
        fun size(of: Float) = with(density) { of.dp.toSp() }
        if (label != null) BasicText(
            label, softWrap = false, maxLines = 1, autoSize = TextAutoSize.StepBased(size(11f), size(15 * density.fontScale.coerceAtMost(1.15f)), size(0.5f)),
            style = TextStyle(colour, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
                textDecoration = if (isUnderlined) TextDecoration.Underline else null),
        )
        else Icon(painterResource(picture), null, Modifier.size(20.dp).rotate(turned), colour)
    }
}
