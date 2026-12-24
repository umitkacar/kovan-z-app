package io.github.umitkacar.kovanz.joy

/**
 * Who may look at the page when the person does not (the blur of the iPhone app). It holds for the whole app and asks no page: the
 * list, too, says what each agent works on. The sample hive shows nobody's work and stays free.
 */
object CoverRule {
    private const val ANDROID_13 = 33

    /**
     * [isPaired]: null while nobody knows yet, just after the start; then it counts as paired. [hasFocus]: the window of the app has
     * it. [isInOwnWindow]: a dialog or a menu of the app has it, or gets it now. [isAskingForTheOwner]: the question of the closed
     * door lies over the app, and behind it is nothing to see. [isSideBySide]: the person has put the app beside another one, and
     * wants to see it while the other one has the focus.
     */
    fun isCovered(isPaired: Boolean?, hasFocus: Boolean, isInOwnWindow: Boolean, isAskingForTheOwner: Boolean, isSideBySide: Boolean) =
        isPaired != false && !hasFocus && !isInOwnWindow && !isAskingForTheOwner && !isSideBySide

    /** Android 10 to 12 can keep a page out of the recent apps only together with every screenshot of it. */
    fun isSecret(isPaired: Boolean?, sdk: Int) = isPaired != false && sdk < ANDROID_13

    /** From Android 13 on there is a word for the recent apps alone, and the person's own screenshots still work. */
    fun hasOwnWord(sdk: Int) = sdk >= ANDROID_13
}
