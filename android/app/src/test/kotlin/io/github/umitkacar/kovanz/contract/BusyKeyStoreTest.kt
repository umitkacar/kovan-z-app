package io.github.umitkacar.kovanz.contract

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import io.github.umitkacar.kovanz.contract.NoSignature.Why
import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.Computer
import io.github.umitkacar.kovanz.link.NoAnswer
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.link.PairedStore
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyPairGeneratorSpi
import java.security.KeyStoreSpi
import java.security.PrivateKey
import java.security.Provider
import java.security.ProviderException
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Security
import java.security.UnrecoverableKeyException
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A key store that cannot look for a moment. Android's own then says "none" of a certificate and "no" to containsAlias, the same as for
 * a key that is gone (AndroidKeyStoreSpi). Since Android 12 getKey tells the two apart, before that nothing does. A pairing ends with a
 * lost key, so nothing else may look like one.
 *
 * This is an imitation, written after the classes of Android 10, 11, 12, 13 and 16. No phone was brought to answer like this.
 */
@RunWith(RobolectricTestRunner::class)
class BusyKeyStoreTest {
    private object Unlocked : Phone { override val isInFront = true; override val isLocked = false; override val hasScreenLock = true }
    @get:Rule val folder = TemporaryFolder()
    private val keys = PhoneKeys(Unlocked)
    @Before fun begin() { Security.addProvider(OURS); FakeStore.also { it.key = pair.private; it.certificate = Paper(pair.public); it.isBusy = false; it.isOld = false; it.isBlind = false; it.others.clear(); it.names.clear(); it.deleted.clear() } }
    @After fun end() = Security.removeProvider(OURS.name)
    private fun why(work: () -> Unit): Why? = try { work(); null } catch (e: NoSignature) { e.why }

    @Test fun aCertificateThatCannotBeReadIsNoLostKey() {
        assertEquals(null, why { keys.open("a") })
        FakeStore.certificate = null
        assertEquals(Why.FAILED, why { keys.open("a") })
        FakeStore.key = null
        assertEquals("a key that is gone is gone", Why.LOST, why { keys.open("a") })
    }

    /** It fails once and then answers: the pairing stands, its key was not deleted, and the next reading is signed. */
    @Test fun onePoorMomentEndsNoPairing() {
        val store = PairedStore(File(folder.root, "computer.json"))
        val one = PairedComputer(listOf(Address("127.0.0.1", 1)), "ab".repeat(32), "0123456789abcdef", "home", "a")
        store.write(one)
        val computer = Computer(one, keys, store)
        fun reads() = runBlocking { try { computer.agents(); "read" } catch (e: NoSignature) { e.why.name } catch (_: NoAnswer) { "signed, and nobody is there" } }
        val paper = FakeStore.certificate
        FakeStore.certificate = null
        assertEquals("FAILED", reads())
        assertEquals("the pairing stands and its key too", one to emptyList<String>(), store.read() to FakeStore.deleted)
        FakeStore.certificate = paper
        assertEquals("signed, and nobody is there", reads())
        FakeStore.key = null
        val again = Computer(one, keys, store)
        assertEquals("a key that is really gone ends it", "LOST" to null, runBlocking { try { again.agents(); "read" } catch (e: NoSignature) { e.why.name } } to store.read())
        computer.close()
        again.close()
    }

    /** Before Android 13 the app has to ask itself why a key does not sign. This one is none that the signature takes, so it never does. */
    @Test @Config(sdk = [Build.VERSION_CODES.S]) fun aKeyStoreThatCannotLookHasLostNothing() {
        FakeStore.key = object : PrivateKey { override fun getAlgorithm() = "none"; override fun getFormat() = null; override fun getEncoded() = null }
        val key = keys.open("a")
        assertEquals("it is there", Why.NOT_RELEASED, why { key.sign(ByteArray(1)) })
        FakeStore.isBusy = true
        assertEquals("nobody knows", Why.FAILED, why { key.sign(ByteArray(1)) })
        FakeStore.isBusy = false
        FakeStore.key = null
        assertEquals("it is gone", Why.LOST, why { key.sign(ByteArray(1)) })
    }

    /** Android 10 and 11: the same silence for a key that is gone and for a key store that does not answer. */
    @Test fun anOldKeyStoreHasToShowThatItCanLook() {
        FakeStore.isOld = true
        for (android in listOf(Build.VERSION_CODES.Q, Build.VERSION_CODES.R)) {
            val keys = PhoneKeys(Unlocked, android)
            FakeStore.key = pair.private
            assertEquals(null, why { keys.open("a") })
            assertEquals("no trial for a key that is found", 0, FakeStore.made)
            FakeStore.isBusy = true
            assertEquals("Android $android: nobody knows", Why.FAILED, why { keys.open("a") })
            FakeStore.isBusy = false
            FakeStore.isBlind = true
            assertEquals("Android $android: it makes one and does not find it", Why.FAILED, why { keys.open("a") })
            FakeStore.isBlind = false
            assertEquals("Android $android: and it was there all the time", null, why { keys.open("a") })
            FakeStore.key = null
            assertEquals("Android $android: it is gone", Why.LOST, why { keys.open("a") })
            assertEquals("the trial leaves nothing behind", emptySet<String>(), FakeStore.others.toSet())
            assertEquals("one that signs for nobody", listOf("trial", "trial"), FakeStore.names)
            FakeStore.others += "trial"
            FakeStore.key = pair.private
            assertEquals(null, why { PhoneKeys(Unlocked, android).open("a") })
            assertEquals("the next start clears what was left", emptySet<String>(), FakeStore.others.toSet())
            FakeStore.names.clear()
        }
        FakeStore.key = pair.private
        FakeStore.busyFor = 1
        assertEquals("one poor answer, and the next one is good", null, why { PhoneKeys(Unlocked, Build.VERSION_CODES.R).open("a") })
        assertFalse("nobody touched the key itself", "a" in FakeStore.deleted)
    }

    private class Paper(private val key: PublicKey) : Certificate("none") {
        override fun getEncoded() = ByteArray(0)
        override fun verify(key: PublicKey?) = Unit
        override fun verify(key: PublicKey?, sigProvider: String?) = Unit
        override fun toString() = "paper"
        override fun getPublicKey() = key
    }

    private companion object {
        val pair by lazy { KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair() }
        val OURS = object : Provider("AndroidKeyStore", 1.0, "") { init { putService(object : Service(this, "KeyPairGenerator", "EC", "FakeMaker", null, null) { override fun newInstance(parameter: Any?) = FakeMaker() }); putService(object : Service(this, "KeyStore", "AndroidKeyStore", "FakeStore", null, null) { override fun newInstance(parameter: Any?) = FakeStore }) } }
    }

    private class FakeMaker : KeyPairGeneratorSpi() {
        private var name = ""
        override fun initialize(size: Int, random: SecureRandom?) = Unit
        override fun initialize(spec: AlgorithmParameterSpec?, random: SecureRandom?) { name = (spec as KeyGenParameterSpec).keystoreAlias }
        override fun generateKeyPair(): KeyPair { if (FakeStore.isBusy) throw ProviderException("busy"); FakeStore.others += name; FakeStore.names += name; return pair }
    }

    private object FakeStore : KeyStoreSpi() {
        var key: Key? = null
        var certificate: Certificate? = null
        var isBusy = false
        /** So many of the next answers of getKey are poor ones. */
        var busyFor = 0
        /** Android 10 or 11: getKey is silent too. */
        var isOld = false
        /** It makes keys and finds none. */
        var isBlind = false
        /** What was made beside the key of the test. */
        val others = mutableSetOf<String>()
        val names = mutableListOf<String>()
        val made get() = names.size
        override fun engineGetKey(alias: String?, password: CharArray?) = when {
            busyFor > 0 -> { busyFor--; null }
            isBlind -> null
            isBusy -> if (isOld) null else throw UnrecoverableKeyException("busy")
            else -> key
        }
        override fun engineGetCertificate(alias: String?) = certificate.takeUnless { isBusy }
        /** As in Android: false for a key that is gone, and also when it could not look. */
        override fun engineContainsAlias(alias: String?) = !isBusy && !isBlind && (alias in others || key != null)
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
        override fun engineAliases(): Enumeration<String> = Collections.emptyEnumeration()
        override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
        override fun engineGetCreationDate(alias: String?): Date? = null
        override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = Unit
        val deleted = mutableListOf<String?>()
        override fun engineDeleteEntry(alias: String?) { deleted += alias; others -= alias.orEmpty() }
        override fun engineSize() = 0
        override fun engineIsKeyEntry(alias: String?) = true
        override fun engineIsCertificateEntry(alias: String?) = false
        override fun engineGetCertificateAlias(cert: Certificate?): String? = null
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
    }
}
