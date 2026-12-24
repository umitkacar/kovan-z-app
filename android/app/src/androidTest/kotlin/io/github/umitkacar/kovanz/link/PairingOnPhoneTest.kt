package io.github.umitkacar.kovanz.link

import android.app.KeyguardManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.umitkacar.kovanz.MainActivity
import io.github.umitkacar.kovanz.contract.Phone
import io.github.umitkacar.kovanz.contract.PhoneKeys
import io.github.umitkacar.kovanz.contract.ThisPhone
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The whole way on a real Android: its key store, its network, the app in front. The computer is src/test/host.py, whose
 * link comes in as `-e link` in base64; somebody there answers with yes.
 */
@RunWith(AndroidJUnit4::class)
class PairingOnPhoneTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val link = InstrumentationRegistry.getArguments().getString("link")?.let { String(Base64.getDecoder().decode(it)) }

    @Test fun aPhoneIsPairedAndReadsTheAgents() {
        assumeTrue("needs the argument link and an open phone", link != null && !context.getSystemService(KeyguardManager::class.java).isDeviceLocked)
        val offer = Offer.read(link!!)
        val store = Computers(context)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val phone = AtomicReference<Phone>()
            scenario.onActivity { phone.set(ThisPhone(it, it.lifecycle)) }
            val keys = PhoneKeys(phone.get())
            try {
                val other = Offer.read(link.replace(offer.fingerprint, "ab".repeat(32)))
                assertEquals(NoAnswer.Why.WRONG_COMPUTER, assertThrows(NoAnswer::class.java) { runBlocking { Pairer(keys, store).pair(other, "Emulator") {} } }.why)
                val paired = runBlocking { Pairer(keys, store).pair(offer, "Emulator") { } }
                assertEquals(paired, store.open())
                val sessions = runBlocking { Computer(paired, keys, store.store(paired.id)).agents() }
                assertEquals(listOf("demo"), sessions.map { it.name })
                assertTrue(sessions.single().panes.isNotEmpty())
            } finally {
                store.open()?.let { store.forget(it) }
                keys.forgetAllBut(emptySet())
            }
        }
    }
}
