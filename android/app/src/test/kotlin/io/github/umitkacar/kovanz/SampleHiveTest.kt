package io.github.umitkacar.kovanz

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The sample hive as the app reads it: the file of the iPhone app, out of the app's own assets. */
@RunWith(RobolectricTestRunner::class)
class SampleHiveTest {
    private val text = ApplicationProvider.getApplicationContext<Context>().assets.open(SampleHive.FILE).use { it.reader().readText() }
    private val hive = SampleHive.read(text)

    private fun states(seconds: Long) = hive.at(seconds).associate { it.name to it.state }

    @Test fun oneWaitsAndTheOthersWorkRestOrAreDone() {
        val states = states(0).values.groupingBy { it }.eachCount()
        assertEquals(mapOf(AgentState.NEEDS_YOU to 1, AgentState.WORKING to 3, AgentState.DONE to 2, AgentState.STANDBY to 1), states)
        assertEquals("Testler geçti. PR'ı açayım mı?", hive.at(0).single { it.state == AgentState.NEEDS_YOU }.question!!["tr"])
    }

    @Test fun workEndsAtItsTimeAndNotBefore() {
        assertEquals(25L, hive.nextChangeAfter(0))
        assertEquals(AgentState.WORKING, states(24)["ios-builder"])
        assertEquals(AgentState.DONE, states(25)["ios-builder"])
        assertEquals(75L, hive.nextChangeAfter(25))
        assertEquals(150L, hive.nextChangeAfter(75))
        assertNull(hive.nextChangeAfter(150))
        assertEquals(0, states(150).values.count { it == AgentState.WORKING })
    }

    @Test fun aTextWithoutItsTurkishIsNotRead() {
        val broken = text.replaceFirst("\"tr\"", "\"xx\"")
        assertThrows(JSONException::class.java) { SampleHive.read(broken) }
    }

    /** The same names and answers as testANameKeepsItsWorker in KovanKit: one agent, one bee, on both phones. */
    @Test fun aNameHasTheBeeOfTheIPhone() {
        val names = listOf("planner", "builder", "reviewer", "tester", "docs", "helper")
        assertEquals(listOf(Worker.VETERAN, Worker.ROVER, Worker.SCOUT, Worker.VETERAN, Worker.VETERAN, Worker.BUILDER), names.map(Worker::of))
    }
}
