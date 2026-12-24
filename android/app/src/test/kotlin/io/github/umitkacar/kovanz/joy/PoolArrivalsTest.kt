package io.github.umitkacar.kovanz.joy

import org.junit.Assert.assertEquals
import org.junit.Test

class PoolArrivalsTest {
    private val seen = mutableListOf<String>()
    private val arrivals = PoolArrivals { file, id, isRead -> seen += "$file $id $isRead" }

    @Test fun theNameComesFirst() {
        arrivals.named(1, "wings-tap")
        assertEquals(emptyList<String>(), seen)
        arrivals.read(1, true)
        assertEquals(listOf("wings-tap 1 true"), seen)
    }

    /** Else the opening would wait for this file for ever. */
    @Test fun theFileIsReadBeforeItsNameIsKnown() {
        arrivals.read(2, true)
        arrivals.read(3, false)
        assertEquals(emptyList<String>(), seen)
        arrivals.named(3, "down")
        arrivals.named(2, "wings-key")
        assertEquals(listOf("down 3 false", "wings-key 2 true"), seen)
    }

    @Test fun eachFileArrivesOnce() {
        arrivals.named(1, "dance")
        arrivals.read(1, true)
        arrivals.named(4, "done1")
        arrivals.read(4, true)
        assertEquals(2, seen.size)
    }
}
