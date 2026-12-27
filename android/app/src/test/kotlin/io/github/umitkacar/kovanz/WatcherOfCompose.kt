package io.github.umitkacar.kovanz

import android.os.Looper
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.AndroidUiDispatcher
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.EmptyCoroutineContext
import org.robolectric.Shadows.shadowOf

/**
 * One watcher in the whole process hears that a state was written, and has the pages drawn anew. A test that writes in its last moment leaves it
 * waiting for a message of the main thread, and Robolectric throws that message away behind the test. The watcher believes for good that it is under
 * way, and in every test behind that one nothing is drawn anew by itself: "it does not appear" is green there, whatever the app does.
 * So before each test it is woken where that has happened, and asked. Before the first test of a class it is asked in any case. Where it does not
 * answer the test falls.
 */
object WatcherOfCompose {
    private val watcher = Class.forName("androidx.compose.ui.platform.GlobalSnapshotManager")
    private val hasStarted = flag("started")
    /** It has been told of a write, and nothing was passed on since. */
    private val isTold = flag("sent")
    private var before = "nobody"
    /** Each process of the tests has a watcher and an order of its own. */
    private val process: String? = System.getProperty("org.gradle.test.worker")

    private fun flag(name: String) = watcher.getDeclaredField(name).apply { isAccessible = true }.get(null) as AtomicBoolean
    private fun field(name: String) = AndroidUiDispatcher::class.java.getDeclaredField(name).apply { isAccessible = true }

    /** Nothing is under way when a test begins. Whatever says so waits for a message that is gone. */
    fun answers(test: String) {
        val last = before
        before = test
        // Nobody has drawn anything with Compose in this process yet.
        if (!hasStarted.get()) return
        val thread = AndroidUiDispatcher.Main[ContinuationInterceptor] as AndroidUiDispatcher
        val waits = listOf("scheduledTrampolineDispatch", "scheduledFrameDispatch").map(::field)
        val isDumb = isTold.get() || waits.first().getBoolean(thread)
        synchronized(checkNotNull(field("lock").get(thread))) { waits.forEach { it.setBoolean(thread, false) } }
        if (isDumb) {
            println("WATCHER OF COMPOSE: process $process, dumb behind $last, woken before $test")
            isTold.set(false)
            // With this one the thread takes up all that has waited there, and the watcher is among it.
            thread.dispatch(EmptyCoroutineContext) {}
            shadowOf(Looper.getMainLooper()).idle()
        }
        // One that has ended for good says nothing of it.
        if (isDumb || test.substringBefore('.') != last.substringBefore('.')) check(hears()) {
            "behind $last the watcher of Compose hears nothing any more: in $test nothing would be drawn anew by itself"
        }
    }

    /** Whether a write is passed on without anybody's help. */
    fun hears(): Boolean {
        val state = mutableIntStateOf(0)
        // Only what was there before the write counts as changed.
        Snapshot.notifyObjectsInitialized()
        var isHeard = false
        val observer = Snapshot.registerApplyObserver { changed, _ -> if (state in changed) isHeard = true }
        try {
            state.intValue = 1
            shadowOf(Looper.getMainLooper()).idle()
        } finally { observer.dispose() }
        return isHeard
    }
}
