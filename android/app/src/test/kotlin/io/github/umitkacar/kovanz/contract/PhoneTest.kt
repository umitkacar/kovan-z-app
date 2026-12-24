package io.github.umitkacar.kovanz.contract

import android.app.KeyguardManager
import android.security.KeyStoreException
import android.security.keystore.KeyPermanentlyInvalidatedException
import androidx.activity.ComponentActivity
import io.github.umitkacar.kovanz.contract.NoSignature.Why
import java.io.IOException
import java.security.InvalidKeyException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** What the phone says before it signs, and what a failure means. The key store itself: PhoneKeysTest, on a real Android. */
@RunWith(RobolectricTestRunner::class)
class PhoneTest {
    @Test fun thePhoneSaysWhetherSomebodyLooks() {
        val guard = shadowOf(RuntimeEnvironment.getApplication().getSystemService(KeyguardManager::class.java))
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val phone = ThisPhone(activity.get(), activity.get().lifecycle)
        assertTrue(phone.isInFront)
        assertEquals(listOf(false, false), listOf(phone.isLocked, phone.hasScreenLock))
        guard.setIsDeviceSecure(true)
        guard.setIsDeviceLocked(true)
        assertEquals(listOf(true, true), listOf(phone.isLocked, phone.hasScreenLock))
        activity.pause()
        assertFalse("something else stands before it", phone.isInFront)
        activity.resume()
        assertTrue(phone.isInFront)
        activity.pause().stop().destroy()
        assertFalse(phone.isInFront)
    }

    @Test fun everyAndroidAsksForAnUnlockedPhone() {
        assertTrue(PhoneKeys.spec("a").isUnlockedDeviceRequired)
        assertFalse("the one that can only listen", PhoneKeys.spec("a", Purpose.LISTENS).isUnlockedDeviceRequired)
        assertEquals(listOf(31, 32, 33, 34), (29..37).filter { PhoneKeys.needsScreenLock(it) })
    }

    /** The key store's own exception has no open constructor. */
    private fun said(code: Int) = InvalidKeyException("Keystore operation failed", KeyStoreException::class.java
        .getDeclaredConstructor(Int::class.javaPrimitiveType, String::class.java).apply { isAccessible = true }.newInstance(code, "from the test") as Exception)

    @Test fun sinceAndroid13TheKeyStoreNamesItsReason() {
        fun why(e: Exception) = PhoneKeys.whyNot(e, 33) { throw AssertionError("nobody has to ask") }
        assertEquals("device locked", Why.NOT_RELEASED, why(said(-72)))
        assertEquals("key not found", Why.LOST, why(said(7)))
        assertEquals("an error without a meaning", Why.FAILED, why(said(-1000)))
        assertEquals(Why.LOST, why(KeyPermanentlyInvalidatedException()))
        assertEquals("a pairing does not end because of a word nobody knows", listOf(Why.FAILED, Why.FAILED, Why.FAILED),
            listOf(InvalidKeyException(), UnrecoverableKeyException(), ProviderException(IOException())).map(::why))
    }

    @Test fun beforeAndroid13TheKeyItselfTells() {
        for (android in 29..32) {
            assertEquals(Why.NOT_RELEASED, PhoneKeys.whyNot(InvalidKeyException(), android) { true })
            assertEquals(Why.LOST, PhoneKeys.whyNot(InvalidKeyException(), android) { false })
            assertEquals(Why.LOST, PhoneKeys.whyNot(KeyPermanentlyInvalidatedException(), android) { true })
            assertEquals(Why.FAILED, PhoneKeys.whyNot(InvalidKeyException(), android) { throw java.security.KeyStoreException() })
            assertEquals(Why.FAILED, PhoneKeys.whyNot(ProviderException(), android) { false })
        }
    }
}
