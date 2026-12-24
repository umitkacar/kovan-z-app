package io.github.umitkacar.kovanz.joy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules of the door, case by case as AppGateTests of the iPhone app at 38a59a30. */
class AppGateTest {
    @Test fun aPhoneThatOnlyWatchesHasNoDoor() {
        val gate = AppGate(isNeeded = false)
        assertTrue(gate.isOpen)
        assertNull(gate.ask(byItself = true))
        gate.leave(isNeeded = false)
        assertTrue(gate.isOpen)
    }

    @Test fun itOpensForTheOwnerAndClosesBehindTheApp() {
        val gate = AppGate(isNeeded = true)
        assertFalse(gate.isOpen)
        val id = gate.ask(byItself = true)!!
        assertTrue(gate.isAsking)
        assertTrue(gate.answer(id, isOwner = true))
        assertTrue(gate.isOpen)
        assertFalse(gate.isAsking)
        gate.leave(isNeeded = true)
        assertFalse(gate.isOpen)
        assertNotNull("and asks again by itself", gate.ask(byItself = true))
    }

    @Test fun afterANoOnlyThePersonAsksAgain() {
        val gate = AppGate(isNeeded = true)
        assertFalse(gate.answer(gate.ask(byItself = true)!!, isOwner = false))
        assertFalse(gate.isOpen)
        assertNull("the question does not come back for ever", gate.ask(byItself = true))
        assertTrue(gate.answer(gate.ask(byItself = false)!!, isOwner = true))
    }

    @Test fun aLateYesOpensNothing() {
        val gate = AppGate(isNeeded = true)
        val old = gate.ask(byItself = true)!!
        gate.leave(isNeeded = true)
        assertFalse(gate.answer(old, isOwner = true))
        assertFalse(gate.isOpen)
        val new = gate.ask(byItself = true)!!
        assertFalse("also not while another question stands", gate.answer(old, isOwner = true))
        assertTrue(gate.answer(new, isOwner = true))
        assertFalse("an answer counts once", gate.answer(new, isOwner = false))
        assertTrue(gate.isOpen)
    }

    @Test fun oneQuestionAtATime() {
        val gate = AppGate(isNeeded = true)
        assertNotNull(gate.ask(byItself = true))
        assertNull(gate.ask(byItself = false))
    }

    @Test fun theDoorCanBeTakenAway() {
        val gate = AppGate(isNeeded = true)
        val id = gate.ask(byItself = true)!!
        gate.remove()
        assertTrue(gate.isOpen)
        assertFalse(gate.answer(id, isOwner = false))
        assertTrue("an answer to the old question closes nothing", gate.isOpen)
    }
}
