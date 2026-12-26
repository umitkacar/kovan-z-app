package io.github.umitkacar.kovanz.hive

import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi

/** Which of our composables have run while [what] went on, and how often. One that Compose has passed over is not among them. */
@OptIn(InternalComposeTracingApi::class)
internal fun composed(what: () -> Unit): Map<String, Int> {
    val names = mutableListOf<String>()
    Composer.setTracer(object : CompositionTracer {
        // As the compiler writes it: "io.github.umitkacar.kovanz.hive.AgentRow (AgentList.kt:150)".
        override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) { if (info.startsWith("io.github.umitkacar.kovanz.")) synchronized(names) { names += info.substringBefore(" (").substringAfterLast('.') } }
        override fun traceEventEnd() = Unit
        override fun isTraceInProgress() = true
    })
    try { what() } finally { Composer.setTracer(null) }
    return synchronized(names) { names.groupingBy { it }.eachCount() }
}
