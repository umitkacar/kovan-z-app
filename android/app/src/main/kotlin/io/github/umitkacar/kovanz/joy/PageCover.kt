package io.github.umitkacar.kovanz.joy

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import io.github.umitkacar.kovanz.R

/**
 * Lies over everything that the app draws as soon as its window loses the focus, before the next picture and without a fade: in the
 * recent apps or under the shade. Make it in onCreate, before setContent. [isAskingForTheOwner]: see [CoverRule].
 *
 * It is no page of the app but the front of the window, so no page can forget it. A dialog or a menu is a window of its own and lies
 * over that front: it is not drawn while the page is covered. Android draws it from the window itself in the recent apps.
 */
class PageCover(private val activity: Activity, private val isAskingForTheOwner: () -> Boolean, private val sdk: Int = Build.VERSION.SDK_INT,
    /** Two halves of the screen, or a small window over another app. */
    private val isSideBySide: () -> Boolean = { activity.isInMultiWindowMode }) {
    private val window = activity.window
    private val front = window.decorView.findViewById<FrameLayout>(android.R.id.content)
    internal var isPaired: Boolean? = null; private set
    /** The colour behind the pages, by day or at night. */
    var ground = Color.BLACK
    /** Windows of the app beside its page, such as a menu, whose focus is watched while the page has none. */
    private val watched = mutableMapOf<View, ViewTreeObserver.OnWindowFocusChangeListener>()

    val isCovered: Boolean get() = front.foreground != null

    init {
        if (CoverRule.hasOwnWord(sdk) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(false)
        tellTheWindow()
        // Android's own frame around the pages lays a foreground along the top only, as high as the picture is.
        front.foregroundGravity = Gravity.FILL
        window.decorView.viewTreeObserver.addOnWindowFocusChangeListener { hasFocus -> look(hasFocus) }
    }

    /** Whether a computer is paired. Say it before the first picture that shows something of it, and when the pairing is taken off. */
    fun paired(isPaired: Boolean?) {
        if (isPaired == this.isPaired) return
        this.isPaired = isPaired
        tellTheWindow()
        look(window.decorView.hasWindowFocus())
    }

    /** The app has got a half of the screen, or lost it: the focus says nothing of that. */
    fun modeChanged() = look(window.decorView.hasWindowFocus())

    private fun tellTheWindow() = window.setFlags(if (CoverRule.isSecret(isPaired, sdk)) WindowManager.LayoutParams.FLAG_SECURE else 0, WindowManager.LayoutParams.FLAG_SECURE)

    private fun look(hasFocus: Boolean) {
        if (hasFocus) wasInFront = true
        val own = if (hasFocus) emptyList() else ownWindows()
        watch(own)
        if (hasFocus) left.clear() else left.retainAll(own.toSet())
        val covers = CoverRule.isCovered(isPaired, hasFocus, own.any { it !in left }, isAskingForTheOwner(), isSideBySide())
        // While the app starts its window has no focus yet: the opening would flash.
        if (covers && !wasInFront) return
        if (covers != isCovered) front.foreground = if (covers) picture() else null
        hide(if (covers) otherWindows() else emptyList())
    }

    /** What each window of the app beside its page had before it was hidden. Not taken away: it would lose its place and what was typed. */
    private val hidden = mutableMapOf<View, Float>()

    private fun hide(windows: List<View>) {
        for (view in windows) if (view !in hidden) { hidden[view] = view.alpha; view.alpha = 0f }
        for (view in hidden.keys - windows.toSet()) view.alpha = hidden.remove(view) ?: 1f
    }

    /** What lies over the page. The page of another activity is none of it: when the phone is turned, the old and the new one can meet here. */
    private fun otherWindows() = WindowInspector.getGlobalWindowViews().filter {
        it !== window.decorView && it.isAttachedToWindow && (it.layoutParams as? WindowManager.LayoutParams)?.type != WindowManager.LayoutParams.TYPE_BASE_APPLICATION
    }

    /** Those that can take the focus. A bar over chosen words, or a word of help, cannot. */
    private fun ownWindows() = otherWindows().filter { view ->
        view.isShown &&
            (view.layoutParams as? WindowManager.LayoutParams)?.let { it.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE == 0 } == true
    }

    /** Own windows that lost the focus while the page did not get it: the person has left the app out of a menu. A new one is on its way to it. */
    private val left = mutableSetOf<View>()

    private fun watch(own: List<View>) {
        for ((view, listener) in watched) if (view !in own && view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnWindowFocusChangeListener(listener)
        watched.keys.retainAll(own.toSet())
        for (view in own) if (view !in watched) {
            val listener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
                if (hasFocus) left -= view else left += view
                look(window.decorView.hasWindowFocus())
            }
            watched[view] = listener
            view.viewTreeObserver.addOnWindowFocusChangeListener(listener)
        }
    }

    /** The queen on the plain ground, so that the person knows the app. */
    @SuppressLint("UseCompatLoadingForDrawables")
    private fun picture(): Drawable = LayerDrawable(arrayOf(ColorDrawable(ground), activity.getDrawable(R.drawable.queen_asleep))).apply {
        val side = (160 * activity.resources.displayMetrics.density).toInt()
        setLayerSize(1, side, side)
        setLayerGravity(1, Gravity.CENTER)
    }

    internal companion object {
        /** In this run of the app. A page that is made anew, when the phone is turned beside another app, is covered from the start. */
        var wasInFront = false
    }
}
