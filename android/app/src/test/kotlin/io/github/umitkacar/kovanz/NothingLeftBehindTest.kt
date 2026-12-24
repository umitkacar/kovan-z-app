package io.github.umitkacar.kovanz

import java.io.File
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** A code, a claim, a signature or a word of a talk must not stand where another program or another phone could read it. */
class NothingLeftBehindTest {
    private val main = File(System.getProperty("kovanz.main")!!)

    @Test fun nothingIsWrittenIntoALog() {
        val sources = main.resolve("kotlin").walk().filter { it.extension == "kt" }.toList()
        assertTrue("the sources are there", sources.size > 20)
        val log = Regex("""android\.util\.Log|\bLog\.[a-z]+\(|\bprint(ln|StackTrace)?\(|System\.(out|err)|Timber|HttpLoggingInterceptor""")
        assertEquals(emptyList<String>(), sources.flatMap { file -> file.readLines().filter(log::containsMatchIn).map { "${file.name}: $it" } })
    }

    /** The manifest that goes into the package, with what the libraries add to it: from Android 12 on allowBackup alone does not stop a transfer to a new phone. */
    @Test fun nothingGoesIntoABackupOrToAnotherPhone() {
        val loader = NothingLeftBehindTest::class.java.classLoader!!
        val built = Properties().apply { loader.getResourceAsStream("com/android/tools/test_config.properties")!!.use(::load) }
        val app = elements(File(built.getProperty("android_merged_manifest")), "application").single()
        assertEquals(listOf("false", "@xml/nothing_leaves"), listOf("allowBackup", "dataExtractionRules").map { app.getAttributeNS("http://schemas.android.com/apk/res/android", it) })

        val rules = main.resolve("res/xml/nothing_leaves.xml")
        val everywhere = listOf("root", "file", "database", "sharedpref", "external").flatMap { if (it == "external") listOf(it) else listOf(it, "device_$it") }.toSet()
        for (way in listOf("cloud-backup", "device-transfer")) {
            val part = elements(rules, way).single()
            val excluded = part.getElementsByTagName("exclude").let { all -> (0 until all.length).map { all.item(it) as Element } }
            assertEquals(way, everywhere, excluded.map { it.getAttribute("domain") }.toSet())
            assertTrue(way, excluded.all { it.getAttribute("path") == "." })
            assertEquals(way, 0, part.getElementsByTagName("include").length)
        }
    }

    private fun elements(file: File, name: String): List<Element> =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(file).getElementsByTagName(name).let { all -> (0 until all.length).map { all.item(it) as Element } }
}
