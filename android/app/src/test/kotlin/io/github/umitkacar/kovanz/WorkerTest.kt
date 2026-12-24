package io.github.umitkacar.kovanz

import org.junit.Assert.assertEquals
import org.junit.Test

class WorkerTest {
    /** The same names and answers as testANameKeepsItsWorker in KovanKit: one agent, one bee, on both phones. */
    @Test fun aNameHasTheBeeOfTheIPhone() {
        val names = listOf("planner", "builder", "reviewer", "tester", "docs", "helper")
        assertEquals(listOf(Worker.VETERAN, Worker.ROVER, Worker.SCOUT, Worker.VETERAN, Worker.VETERAN, Worker.BUILDER), names.map(Worker::of))
    }
}
