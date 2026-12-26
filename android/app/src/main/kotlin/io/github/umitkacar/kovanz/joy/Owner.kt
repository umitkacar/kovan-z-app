package io.github.umitkacar.kovanz.joy

import android.app.Activity
import android.app.KeyguardManager
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.settings.LanguageStore

/** What the button of the door shows: how this phone will know its owner. */
enum class OwnerSign(@param:DrawableRes val picture: Int) {
    FINGER(R.drawable.ic_finger), FACE(R.drawable.ic_face), LOCK(R.drawable.ic_lock_open);

    companion object {
        /** [knowsOne]: a finger, a face or an eye that counts here is kept on this phone. Android does not say which. Where it can be more than one, the lock says nothing wrong. */
        fun of(knowsOne: Boolean, hasFinger: Boolean, hasFace: Boolean, hasEye: Boolean): OwnerSign = when {
            !knowsOne || hasEye || hasFinger == hasFace -> LOCK
            hasFinger -> FINGER
            else -> FACE
        }
    }
}

/** Asks whether the owner of the phone is there. */
interface Owner {
    val sign: OwnerSign get() = OwnerSign.LOCK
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

    override val sign: OwnerSign get() = OwnerSign.of(knowsOne, has(PackageManager.FEATURE_FINGERPRINT), has(PackageManager.FEATURE_FACE), has(PackageManager.FEATURE_IRIS))

    private fun has(part: String) = activity.packageManager.hasSystemFeature(part)

    /** As [prompt] asks: a face that only a camera has seen is none. */
    @Suppress("DEPRECATION")
    private val knowsOne: Boolean get() {
        val known = activity.getSystemService(BiometricManager::class.java) ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return known.canAuthenticate(Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
        return known.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
    }

    override fun ask(answer: (Boolean) -> Unit) {
        // A phone without a screen lock has no owner to ask: it is as open as its owner left it.
        if (!isLockable) return answer(true)
        question(R.string.open_the_hive, R.string.opens_only_for_you, answer)
    }

    override fun askFor(why: Int, answer: (Boolean) -> Unit) { if (isLockable) question(why, null, answer) else answer(false) }

    private val isLockable get() = activity.getSystemService(KeyguardManager::class.java).isDeviceSecure

    internal fun prompt(@StringRes title: Int, @StringRes more: Int?): BiometricPrompt {
        // It stands outside the page, where nobody lays the language of the app over the words.
        val texts = LanguageStore(activity).speaks(activity)
        val prompt = BiometricPrompt.Builder(activity).setTitle(texts.getString(title))
        more?.let { prompt.setDescription(texts.getString(it)) }
        // A face that only a camera has seen can be a picture, so it does not count here. Such a phone asks for the PIN.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) prompt.setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
        else @Suppress("DEPRECATION") prompt.setDeviceCredentialAllowed(true)
        return prompt.build()
    }

    private fun question(@StringRes title: Int, @StringRes more: Int?, answer: (Boolean) -> Unit) =
        prompt(title, more).authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = answer(true)
            // Every way in which the question ends without a yes. A finger that was not known ends nothing: the phone asks on.
            override fun onAuthenticationError(code: Int, words: CharSequence) = answer(false)
        })
}
