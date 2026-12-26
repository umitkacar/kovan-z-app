package io.github.umitkacar.kovanz

import android.view.Window
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class KeysThatAllowTest {
    /** A new Android may bring another one with a body. Kotlin would drop it without a word, and the window would never hear of it. */
    @Test fun allThatAWindowIsToldIsHandedOn() {
        val known = Steps::class.java.declaredMethods.map { it.name to it.parameterTypes.toList() }.toSet()
        val withABody = Window.Callback::class.java.methods.filterNot { Modifier.isAbstract(it.modifiers) }.map { it.name to it.parameterTypes.toList() }
        assertTrue("the known ones are seen", withABody.size >= 2)
        assertEquals("not handed on", emptyList<Any>(), withABody.filterNot { it in known })
    }
}
