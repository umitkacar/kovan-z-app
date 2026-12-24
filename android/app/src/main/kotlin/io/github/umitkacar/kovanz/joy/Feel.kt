package io.github.umitkacar.kovanz.joy

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import io.github.umitkacar.kovanz.hive.HiveStory

/** The two touches of the hand: something went well, or something wants to be looked at. */
enum class Touch { GOOD, LOOK }

/** The phone's own setting for touches decides whether anything is felt, so this asks for no permission. */
fun View.feels(touch: Touch) {
    val isNew = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    performHapticFeedback(when (touch) {
        Touch.GOOD -> if (isNew) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CONTEXT_CLICK
        Touch.LOOK -> if (isNew) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
    })
}

/**
 * What the hive feels like in the hand (Feel of the iPhone app). Of the news only two are worth a touch: an agent began to wait for the
 * person, and an agent finished. HiveStory decides when.
 */
fun View.feels(beat: HiveStory.Beat) = feels(when (beat.kind) {
    HiveStory.Beat.Kind.NEEDS_YOU -> Touch.LOOK
    HiveStory.Beat.Kind.HONEY -> Touch.GOOD
})
