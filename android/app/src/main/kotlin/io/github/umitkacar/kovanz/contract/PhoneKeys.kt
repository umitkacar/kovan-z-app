package io.github.umitkacar.kovanz.contract

import android.os.Build
import android.security.KeyStoreException
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.ProviderException
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.util.UUID

/**
 * The keys of this phone, one for each computer it is paired with, in the phone's own key store. The secret half never
 * leaves it, not even into this app. What the app keeps is a name, and without this phone the name opens nothing.
 *
 * No key signs on a locked phone. The key store sees to that, and this app asks the [phone] itself before each signature.
 */
class PhoneKeys(private val phone: Phone) {
    private val store: KeyStore get() = KeyStore.getInstance(STORE).apply { load(null) }

    /** Makes a new key and gives its name. */
    fun make(): String {
        if (needsScreenLock() && !phone.hasScreenLock) throw NoSignature(NoSignature.Why.NO_SCREEN_LOCK)
        val name = PREFIX + UUID.randomUUID()
        try {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE).run {
                initialize(spec(name))
                generateKeyPair()
            }
        } catch (e: GeneralSecurityException) { throw NoSignature(NoSignature.Why.FAILED, e) }
        catch (e: ProviderException) { throw NoSignature(NoSignature.Why.FAILED, e) }
        return name
    }

    /** The key with this name. */
    fun open(name: String): PhoneKey {
        val (secret, open) = reading(name) {
            store.run { getKey(name, null) as? PrivateKey to getCertificate(name)?.publicKey as? ECPublicKey }
        }
        if (secret == null || open == null) throw NoSignature(NoSignature.Why.LOST)
        return object : PhoneKey {
            override val publicKey = uncompressed(open.w)
            override fun sign(text: ByteArray): ByteArray {
                if (phone.isLocked || !phone.isInFront) throw NoSignature(NoSignature.Why.AWAY)
                return reading(name) {
                    Signature.getInstance("SHA256withECDSA").run {
                        initSign(secret)
                        update(text)
                        sign()
                    }
                }
            }
        }
    }

    private fun <T> reading(name: String, work: () -> T): T = try { work() }
    catch (e: GeneralSecurityException) { throw NoSignature(lasting(whyNot(e) { store.containsAlias(name) }), e) }
    catch (e: ProviderException) { throw NoSignature(lasting(whyNot(e) { store.containsAlias(name) }), e) }

    /** Android 12 to 14 lose the key with the screen lock and say "locked" first. No PIN is left to release it. */
    private fun lasting(why: NoSignature.Why) =
        if (why == NoSignature.Why.NOT_RELEASED && needsScreenLock() && !phone.hasScreenLock) NoSignature.Why.LOST else why

    /** For good. A key that is not there is as good as forgotten. */
    fun forget(name: String) = store.run { if (containsAlias(name)) deleteEntry(name) }

    /** Forgets what no pairing names: a pairing that was broken off leaves its key behind. */
    fun forgetAllBut(names: Set<String>) = store.aliases().toList().filter { it.startsWith(PREFIX) && it !in names }.forEach(::forget)

    internal companion object {
        private const val STORE = "AndroidKeyStore"
        private const val PREFIX = "computer-"

        /** It does nothing but sign, and only while the phone is unlocked, on every Android. */
        fun spec(name: String): KeyGenParameterSpec = KeyGenParameterSpec.Builder(name, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setUnlockedDeviceRequired(true)
            .build()

        /** Android 12 to 14 cannot make such a key on a phone without a screen lock. */
        fun needsScreenLock(android: Int = Build.VERSION.SDK_INT) = android in Build.VERSION_CODES.S..Build.VERSION_CODES.UPSIDE_DOWN_CAKE

        /** Since Android 13 the key store names its reason. Before, a key that is there and does not sign is one not released. */
        fun whyNot(e: Exception, android: Int = Build.VERSION.SDK_INT, isThere: () -> Boolean): NoSignature.Why {
            if (e is KeyPermanentlyInvalidatedException) return NoSignature.Why.LOST
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && android >= Build.VERSION_CODES.TIRAMISU) {
                val said = generateSequence<Throwable>(e) { it.cause }.take(8).filterIsInstance<KeyStoreException>().firstOrNull()
                return when (said?.numericErrorCode) {
                    KeyStoreException.ERROR_USER_AUTHENTICATION_REQUIRED -> NoSignature.Why.NOT_RELEASED
                    KeyStoreException.ERROR_KEY_DOES_NOT_EXIST, KeyStoreException.ERROR_KEY_CORRUPTED -> NoSignature.Why.LOST
                    else -> NoSignature.Why.FAILED
                }
            }
            if (e !is InvalidKeyException) return NoSignature.Why.FAILED
            return try { if (isThere()) NoSignature.Why.NOT_RELEASED else NoSignature.Why.LOST } catch (_: GeneralSecurityException) { NoSignature.Why.FAILED }
        }
    }
}

/** 65 bytes: a 4, then both numbers with 32 bytes each. A small number keeps its zeros in front. */
internal fun uncompressed(point: ECPoint): ByteArray = byteArrayOf(4) + bytes32(point.affineX) + bytes32(point.affineY)

private fun bytes32(number: BigInteger): ByteArray = number.toByteArray().let { bytes ->
    val digits = bytes.dropWhile { it == 0.toByte() }.toByteArray()
    require(number.signum() >= 0 && digits.size <= 32) { "P-256" }
    ByteArray(32 - digits.size) + digits
}
