package io.github.umitkacar.kovanz.joy

import android.app.Activity
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.annotation.StringRes
import io.github.umitkacar.kovanz.R

/** Asks whether the owner of the phone is there. */
interface Owner {
    /** The question for the PIN is a page of its own on this phone: the app leaves the front for it. */
    val asksOnAPageOfItsOwn: Boolean
    /** [answer] comes once, on the main thread. */
    fun ask(answer: (Boolean) -> Unit)
    /** For something else than the door; [why] stands in the question. False also without a lock: here nobody can say yes for the owner. */
    fun askFor(@StringRes why: Int, answer: (Boolean) -> Unit) = ask(answer)
}

/** The question of the phone itself: finger or face, else PIN, pattern or password. */
class PhoneOwner(private val activity: Activity) : Owner {
    /** Android 10 asks for the PIN on a page of the settings. From Android 11 on it lies over the app, as the finger does. */
    override val asksOnAPageOfItsOwn = Build.VERSION.SDK_INT < Build.VERSION_CODES.R

    override fun ask(answer: (Boolean) -> Unit) {
        // A phone without a screen lock has no owner to ask: it is as open as its owner left it.
        if (!isLockable) return answer(true)
        question(R.string.open_the_hive, R.string.opens_only_for_you, answer)
    }

    override fun askFor(why: Int, answer: (Boolean) -> Unit) { if (isLockable) question(why, null, answer) else answer(false) }

    private val isLockable get() = activity.getSystemService(KeyguardManager::class.java).isDeviceSecure

    private fun question(@StringRes title: Int, @StringRes more: Int?, answer: (Boolean) -> Unit) {
        val prompt = BiometricPrompt.Builder(activity).setTitle(activity.getString(title))
        more?.let { prompt.setDescription(activity.getString(it)) }
        // A face that only a camera has seen can be a picture, so it does not count here. Such a phone asks for the PIN.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) prompt.setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
        else @Suppress("DEPRECATION") prompt.setDeviceCredentialAllowed(true)
        prompt.build().authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = answer(true)
            // Every way in which the question ends without a yes. A finger that was not known ends nothing: the phone asks on.
            override fun onAuthenticationError(code: Int, words: CharSequence) = answer(false)
        })
    }
}
