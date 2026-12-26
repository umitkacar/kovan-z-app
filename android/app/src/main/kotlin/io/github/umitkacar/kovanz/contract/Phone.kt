package io.github.umitkacar.kovanz.contract

import android.app.KeyguardManager
import android.content.Context
import androidx.lifecycle.Lifecycle

/** What the phone says about itself before it signs. */
interface Phone {
    /** The person has this app in front. */
    val isInFront: Boolean
    val isLocked: Boolean
    /** A PIN, a pattern or a password is set. */
    val hasScreenLock: Boolean
}

/** The real one. [lifecycle] is that of the app's activity. */
class ThisPhone(context: Context, private val lifecycle: Lifecycle) : Phone {
    private val guard = context.applicationContext.getSystemService(KeyguardManager::class.java)
    override val isInFront get() = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
    override val isLocked get() = guard.isDeviceLocked
    override val hasScreenLock get() = guard.isDeviceSecure
}

/** A way to the computer that knows why its last call did not leave the phone. */
interface SignedWay {
    /** Null: it was signed, whatever became of it then. */
    val noSignature: NoSignature.Why? get() = null
}

/** The phone did not sign, so nothing may be sent. Each [why] needs another word to the person. */
class NoSignature(val why: Why, cause: Exception? = null) : Exception(why.name, cause) {
    enum class Why {
        /** Android 12 to 14 make the key only on a phone with a screen lock. The person sets one first. */
        NO_SCREEN_LOCK,
        /** The phone is locked, or the app is not in front. Nobody looks, so nobody is told. */
        AWAY,
        /** The phone is open, its key store is not: a face opened it. The person unlocks once with PIN, pattern or password. */
        NOT_RELEASED,
        /** The key is gone or worth nothing. The pairing is over, and only the person begins a new one. */
        LOST,
        /** The key store failed and did not say why. Another try can go well; the pairing stays. */
        FAILED,
    }
}
