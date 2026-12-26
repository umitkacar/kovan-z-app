package io.github.umitkacar.kovanz

import org.junit.Assert.assertEquals
import org.junit.Test

class WithItsWayTest {
    private fun at(name: String, line: Int) = StackTraceElement(name, "go", "File.kt", line)
    private fun Throwable.stoodAt(vararg places: StackTraceElement) = apply { stackTrace = arrayOf(*places) }

    @Test
    fun aPageThatWasNotReachedSaysWhereItWentWrong() {
        val compose = "androidx.compose.ui.node.Measure"
        val inside = IllegalArgumentException("while measuring\nsecond line").stoodAt(at(compose, 1), at("kotlinx.coroutines.Job", 2), at(compose, 3), at(compose, 4), at("io.github.umitkacar.kovanz.talk.TalkView", 5))
        val wrong = IllegalStateException("not idle", inside).stoodAt(at("java.lang.Thread", 6))
        assertEquals(
            listOf(
                "java.lang.IllegalStateException: not idle", "  caused by java.lang.IllegalArgumentException: while measuring",
                "    at $compose.go(File.kt:1)", "    at $compose.go(File.kt:3)", "    at io.github.umitkacar.kovanz.talk.TalkView.go(File.kt:5)",
            ),
            wrong.withItsWay(frames = 2).lines(),
        )
    }
}
