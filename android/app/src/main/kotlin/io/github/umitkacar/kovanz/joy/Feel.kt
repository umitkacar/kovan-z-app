package io.github.umitkacar.kovanz.joy

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import io.github.umitkacar.kovanz.hive.HiveStory

/**
 * What the hive feels like in the hand (Feel of the iPhone app). Only two things are worth a touch: an agent began to wait for the
 * person, and an agent finished. HiveStory decides when; the phone's own setting for touches decides if, so this asks for no permission.
 */
fun View.feels(beat: HiveStory.Beat) {
    performHapticFeedback(when (beat.kind) {
        HiveStory.Beat.Kind.NEEDS_YOU -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
        HiveStory.Beat.Kind.HONEY -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CONTEXT_CLICK
    })
}
