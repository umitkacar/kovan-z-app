package io.github.umitkacar.kovanz.contract

import android.app.KeyguardManager
import android.os.Build
import android.os.ParcelFileDescriptor.AutoCloseInputStream
import android.os.SystemClock
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** On a phone or an emulator, because only a real Android has this key store. */
@RunWith(AndroidJUnit4::class)
class PhoneKeysTest {
    private val fingerprint = "0123456789abcdef".repeat(4)

    private val guard = InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(KeyguardManager::class.java)

    /** Says what the test needs of the app itself; everything else is the real phone. */
    private class Asked(override var isInFront: Boolean = true, override var isLocked: Boolean = false, override var hasScreenLock: Boolean) : Phone
    private val phone = Asked(hasScreenLock = guard.isDeviceSecure)
    private val keys = PhoneKeys(phone)

    @Before fun aScreenLockWhereItMustBe() = assumeTrue("Android 12 to 14 without a screen lock", !PhoneKeys.needsScreenLock() || guard.isDeviceSecure)
    @After fun nothingStays() = keys.forgetAllBut(emptySet())

    private fun assertNoSignature(why: NoSignature.Why, work: () -> Unit) = assertEquals(why, assertThrows(NoSignature::class.java) { work() }.why)

    /** The key that can only listen: it asks nobody whether the phone is open, and it is none of the others. */
    @Test fun theKeyThatListensIsAnotherOne() {
        val ears = PhoneKeys.listening()
        val name = ears.make()
        try {
            keys.forgetAllBut(emptySet())
            val ear = ears.open(name)
            assertTrue("the end of all pairings here is not its own", isGood(ear.publicKey, ear.sign("a".toByteArray()), "a"))
        } finally { ears.forget(name) }
        assertNoSignature(NoSignature.Why.LOST) { ears.open(name) }
    }

    /** As the computer does it: from the 65 bytes of the pairing alone. */
    private fun isGood(publicKey: ByteArray, signature: ByteArray, text: String): Boolean {
        val curve = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }.getParameterSpec(ECParameterSpec::class.java)
        val point = ECPoint(BigInteger(1, publicKey.copyOfRange(1, 33)), BigInteger(1, publicKey.copyOfRange(33, 65)))
        return Signature.getInstance("SHA256withECDSA").run {
            initVerify(KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, curve)))
            update(text.toByteArray())
            verify(signature)
        }
    }

    /** The app's own question is answered with "open" here: the key store must refuse by itself. */
    @Test fun aLockedPhoneSignsNothing() {
        assumeTrue("needs a phone locked with a PIN", guard.isDeviceLocked)
        val key = keys.open(keys.make())
        assertEquals("its public half is no secret", 65, key.publicKey.size)
        assertNoSignature(NoSignature.Why.NOT_RELEASED) { key.sign(byteArrayOf(1)) }
    }

    /** And here the key store would sign: the app refuses by itself. */
    @Test fun nobodyLooksSoNothingIsSigned() {
        assumeFalse("needs an open phone", guard.isDeviceLocked)
        val key = keys.open(keys.make())
        assertTrue(key.sign(byteArrayOf(1)).isNotEmpty())
        phone.isLocked = true
        assertNoSignature(NoSignature.Why.AWAY) { key.sign(byteArrayOf(1)) }
        phone.isLocked = false
        phone.isInFront = false
        assertNoSignature(NoSignature.Why.AWAY) { key.sign(byteArrayOf(1)) }
    }

    @Test fun aCallIsSignedWithTheKeyOfTheStore() {
        assumeFalse("needs an open phone", guard.isDeviceLocked)
        val key = keys.open(keys.make())
        assertEquals(listOf(65, 4), listOf(key.publicKey.size, key.publicKey[0].toInt()))
        val call = Call.say(AgentId("1", "2"), "6F1C2D34-5B6A-4C7D-8E9F-0123456789AB", "Testleri çalıştır")
        val headers = RequestSigner("0123456789abcdef", fingerprint, key).headers(call)
        val text = RequestSigner.text(fingerprint, call, headers.getValue("Kovan-Time"), headers.getValue("Kovan-Nonce"))
        val signature = Base64.getUrlDecoder().decode(headers.getValue("Kovan-Signature"))
        assertTrue(isGood(key.publicKey, signature, text))
        assertFalse(isGood(key.publicKey, signature, text + "x"))
    }

    @Test fun theNameOpensTheSameKeyAgainAndEachComputerHasItsOwn() {
        val (one, other) = keys.make() to keys.make()
        assertNotEquals(one, other)
        assertTrue(keys.open(one).publicKey.contentEquals(keys.open(one).publicKey))
        assertFalse(keys.open(one).publicKey.contentEquals(keys.open(other).publicKey))
    }

    @Test fun theSecretCannotLeaveAndDoesNothingButSign() {
        val secret = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(keys.make(), null) as PrivateKey
        assertNull("no bytes of it", secret.encoded)
        val info = KeyFactory.getInstance(secret.algorithm, "AndroidKeyStore").getKeySpec(secret, KeyInfo::class.java)
        assertEquals(KeyProperties.PURPOSE_SIGN, info.purposes)
        assertEquals(listOf(KeyProperties.DIGEST_SHA256), info.digests.toList())
        assertEquals("made in this phone", KeyProperties.ORIGIN_GENERATED, info.origin)
    }

    @Test fun aForgottenKeyIsGone() {
        val (name, other) = keys.make() to keys.make()
        val held = keys.open(name)
        keys.forget(name)
        assertNoSignature(NoSignature.Why.LOST) { keys.open(name) }
        if (!guard.isDeviceLocked) assertNoSignature(NoSignature.Why.LOST) { held.sign(byteArrayOf(1)) }
        assertNotNull("the other computer stays", keys.open(other))
        keys.forget(name)
    }

    @Test fun aKeyWithoutAPairingIsForgotten() {
        val (paired, brokenOff) = keys.make() to keys.make()
        keys.forgetAllBut(setOf(paired))
        assertNotNull(keys.open(paired))
        assertNoSignature(NoSignature.Why.LOST) { keys.open(brokenOff) }
        assertNoSignature(NoSignature.Why.LOST) { keys.open("computer-that-never-was") }
    }

    /** Takes the screen lock off, so it runs only when it is given the PIN: `-e pin 1234`. For an emulator, never for a phone in use. */
    @Test fun theScreenLockIsTakenOff() {
        val pin = InstrumentationRegistry.getArguments().getString("pin")
        assumeTrue("needs the argument pin and an open phone", pin != null && !guard.isDeviceLocked)
        val name = keys.make()
        val held = keys.open(name)
        assertTrue(held.sign(byteArrayOf(1)).isNotEmpty())
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("locksettings clear --old $pin").let { AutoCloseInputStream(it).use { said -> said.readBytes() } }
        assertFalse("the lock is off", guard.isDeviceSecure)
        phone.hasScreenLock = false
        // The key in the hand, and the key asked for anew as after a start of the app: Android refuses them in two ways.
        fun signs(way: String, sign: () -> ByteArray) = try { sign().isNotEmpty() } catch (e: NoSignature) {
            Log.i("PhoneKeysTest", "$way, Android ${Build.VERSION.SDK_INT}: ${e.why}", e)
            assertEquals(way, NoSignature.Why.LOST, e.why)
            false
        }
        fun works(): Boolean {
            val inHand = signs("in the hand") { held.sign(byteArrayOf(1)) }
            val anew = signs("asked for anew") { keys.open(name).sign(byteArrayOf(1)) }
            return inHand && anew
        }
        val end = SystemClock.elapsedRealtime() + 10_000
        while (PhoneKeys.needsScreenLock() && works() && SystemClock.elapsedRealtime() < end) Thread.sleep(100)
        assertEquals("Android 12 to 14 delete the key with the lock", !PhoneKeys.needsScreenLock(), works())
    }
}
