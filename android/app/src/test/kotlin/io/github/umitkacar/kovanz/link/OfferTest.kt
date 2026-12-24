package io.github.umitkacar.kovanz.link

import io.github.umitkacar.kovanz.link.Address.Kind
import io.github.umitkacar.kovanz.link.Offer.Fault
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** The same links as in the iPhone app's PairingTests. */
class OfferTest {
    private val fp = "ab".repeat(32)
    private val code = "Ab-_".repeat(10) + "xyz"
    private fun link(query: String) = "kovan://pair?$query"

    @Test fun aGoodLink() {
        val offer = Offer.read(" " + link("v=1&host=100.64.0.7&port=8765&fp=$fp&code=$code&name=my%20mac%C3%A7") + "\n")
        assertEquals(listOf("100.64.0.7:8765", fp, code, "my macç"), listOf(offer.address.toString(), offer.fingerprint, offer.code, offer.name))
        assertFalse("the code stays out of every log", code in offer.toString())
        assertNull(Offer.read("KOVAN://PAIR?v=1&host=my-mac.tail1234.ts.net&port=443&fp=$fp&code=$code&name=").name)
        assertEquals("a letter stays whole", "🐝".repeat(64), Offer.read(link("v=1&host=h&port=1&fp=$fp&code=$code&name=" + "%F0%9F%90%9D".repeat(65))).name)
        assertEquals("a+b", Offer.read(link("v=1&host=h&port=1&fp=$fp&code=$code&name=a+b")).name)
    }

    @Test fun anAddressIsPlainDigitsInEveryLanguage() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG-u-nu-arab"))
            assertEquals("100.64.0.1:18783", Address("100.64.0.1", 18783).toString())
            assertEquals("[fd7a:115c::1]:65535", Offer.read(link("v=1&host=fd7a:115c::1&port=65535&fp=$fp&code=$code")).address.toString())
        } finally { Locale.setDefault(before) }
    }

    @Test fun whatFailsACheckIsNotBelieved() {
        fun with(host: String = "h", port: String = "1", fingerprint: String = fp, secret: String = code, version: String = "v=1&") =
            link("${version}host=$host&port=$port&fp=$fingerprint&code=$secret")
        val good = "v=1&host=h&port=1&fp=$fp&code=$code"
        val bad = listOf(
            "not a link" to Fault.NOT_A_LINK, "https://pair?$good" to Fault.NOT_A_LINK, "kovan://other?$good" to Fault.NOT_A_LINK, "" to Fault.NOT_A_LINK,
            link("$good&v=1") to Fault.NOT_A_LINK, link("$good&name=%") to Fault.NOT_A_LINK, link("$good&name=%+1") to Fault.NOT_A_LINK,
            link("$good&name=%FF") to Fault.NOT_A_LINK, link("$good&name=a&%6eame=b") to Fault.NOT_A_LINK,
            with(version = "v=2&") to Fault.VERSION, with(version = "") to Fault.VERSION,
            with(host = "h/evil") to Fault.HOST, with(host = "u@h") to Fault.HOST, with(host = "") to Fault.HOST, with(host = "h%2Fevil") to Fault.HOST,
            with(host = "a:1") to Fault.HOST, with(host = "-h") to Fault.HOST, with(host = "a..b") to Fault.HOST, with(host = "h%0A") to Fault.HOST,
            // They pass for an IPv6 address at first sight, and no phone can call them.
            with(host = "1:2:3") to Fault.HOST, with(host = "x::y") to Fault.HOST, with(host = "::::") to Fault.HOST,
            with(port = "0") to Fault.PORT, with(port = "70000") to Fault.PORT, with(port = "+80") to Fault.PORT, with(port = "٨٠") to Fault.PORT, with(port = "99999999999") to Fault.PORT,
            with(fingerprint = fp.uppercase()) to Fault.FINGERPRINT, with(fingerprint = "abc") to Fault.FINGERPRINT,
            with(secret = "short") to Fault.CODE, with(secret = code.dropLast(1) + "=") to Fault.CODE,
        )
        for ((text, fault) in bad) assertEquals(text, fault, assertThrows(text, Offer.Invalid::class.java) { Offer.read(text) }.fault)
    }

    @Test fun onlyAPrivateAddressIsLearned() {
        assertEquals(listOf(Kind.WIFI, Kind.WIFI, Kind.WIFI, Kind.TAILSCALE), listOf("10.0.0.1", "172.31.0.1", "192.168.0.20", "100.127.0.1").map { Address(it, 1).kind })
        for (other in listOf("8.8.8.8", "172.32.0.1", "100.128.0.1", "127.0.0.1", "010.0.0.1", "10.0.0", "10.0.0.256", "my-mac", "fd7a::1", "")) assertEquals(other, Kind.OTHER, Address(other, 1).kind)
        val paired = PairedComputer(listOf(Address("192.168.0.20", 8765)), fp, "0123456789abcdef", "n", "k")
        val tail = Address("100.64.0.7", 8765)
        assertEquals(paired.addresses + tail, paired.knowing(listOf(tail, tail, Address("8.8.8.8", 8765), Address("10.0.0.9", 22))).addresses)
        assertEquals("nothing usable changes nothing", paired, paired.knowing(listOf(Address("8.8.8.8", 8765))))
        assertEquals("the first one always stays", listOf("192.168.0.20", "10.0.0.1", "10.0.0.2", "10.0.0.3"), paired.knowing((1..9).map { Address("10.0.0.$it", 8765) }).addresses.map { it.host })
    }
}
