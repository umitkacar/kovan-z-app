package io.github.umitkacar.kovanz

import android.app.Application
import android.os.Looper
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The second test runs behind the first one in the same process, as every class behind another one does. */
@RunWith(RobolectricTestRunner::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class ModelOfATestTest {
    class Model(app: Application) : AndroidViewModel(app)

    @Test fun aModelIsStillAtWorkWhenItsTestIsOver() {
        val model = Model(ApplicationProvider.getApplicationContext()).endsWithItsTest()
        work = model.viewModelScope.launch { withContext(Dispatchers.IO) { isBehind.await() }; hasGoneOn = true }
        assertTrue("it is at work, or this shows nothing", work!!.isActive)
    }

    @Test fun behindItsTestItDoesNothingMore() {
        val work = checkNotNull(work) { "the first one runs before this one" }
        isBehind.countDown()
        val end = System.nanoTime() + 10_000_000_000
        while (!work.isCompleted && System.nanoTime() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
        assertEquals("a model has gone on behind its test", true to false, work.isCompleted to hasGoneOn)
    }

    /** One that is forgotten makes another test fall, now and then, and nobody knows why. */
    @Test fun everyModelThatATestMakesEndsWithIt() {
        val made = File(System.getProperty("kovanz.main")!!).resolveSibling("test/kotlin").walk().filter { it.extension == "kt" }
            .flatMap { file -> file.readLines().filter(Regex("""(?<![\w.:])AppModel\(""")::containsMatchIn).map { "${file.name}: ${it.trim()}" } }.toList()
        assertTrue("it finds them, or this shows nothing", made.size > 10)
        assertEquals(emptyList<String>(), made.filter { ".endsWithItsTest()" !in it })
    }

    private companion object {
        val isBehind = CountDownLatch(1)
        var work: Job? = null
        @Volatile var hasGoneOn = false
    }
}
