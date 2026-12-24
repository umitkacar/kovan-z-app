package io.github.umitkacar.kovanz.outside

import android.content.Context
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue

/**
 * The largest letters with which a sentence stands whole in its place: no line below it, and no word broken in the middle, which the
 * letters of Android that shrink by themselves allow.
 */
internal object Letters {
    private const val LEAST_DP = 8f
    /** Some phones draw with a font of their own that is a little wider. */
    private const val SPARE = 0.96f

    fun px(context: Context, text: String, isBold: Boolean, widthPx: Float, heightPx: Float, mostSp: Float, mostLines: Int): Float {
        val metrics = context.resources.displayMetrics
        val least = LEAST_DP * metrics.density
        val width = (widthPx * SPARE).toInt()
        val paint = TextPaint().apply { typeface = if (isBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT }
        val words = text.split(' ')
        var px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, mostSp, metrics)
        while (px > least) {
            paint.textSize = px
            val drawn = StaticLayout.Builder.obtain(text, 0, text.length, paint, width).setBreakStrategy(LineBreaker.BREAK_STRATEGY_SIMPLE).build()
            if (drawn.lineCount <= mostLines && drawn.height <= heightPx && words.all { paint.measureText(it) <= width }) return px
            px -= metrics.density / 2
        }
        return least
    }
}
