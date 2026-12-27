package io.github.umitkacar.kovanz

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory
import androidx.lifecycle.viewModelScope
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.cancel
import org.robolectric.TestLifecycleApplication

/**
 * Each test has an application of its own, with its own folders. androidx keeps the first one that it sees in a static field and gives it to every
 * model that an activity asks for: from the second test on, the app would work in the folders of the first, and a test that looks into its own finds
 * nothing. So a new application takes the place of the old one there. robolectric.properties names this class for all tests.
 *
 * Compose keeps something for the whole process, too: see [WatcherOfCompose].
 */
class AppOfATest : Application(), TestLifecycleApplication {
    override fun onCreate() {
        super.onCreate()
        AndroidViewModelFactory::class.java.getDeclaredField("_instance").apply { isAccessible = true }.set(null, null)
    }

    override fun beforeTest(method: Method) = WatcherOfCompose.answers("${method.declaringClass.simpleName}.${method.name}")
    override fun prepareTest(test: Any) = Unit

    private val made = ConcurrentLinkedQueue<AndroidViewModel>()
    fun ends(model: AndroidViewModel) { made += model }
    override fun afterTest(method: Method) = made.forEach { it.viewModelScope.cancel() }
}

/**
 * A model that a test makes itself has no page that ends it. What it still does behind the test would go on in the next one, while Robolectric
 * makes a new phone: there it finds no app, and that other test falls. So whatever a test makes ends with it, here for all of them.
 */
internal fun <M : AndroidViewModel> M.endsWithItsTest(): M = also { getApplication<AppOfATest>().ends(it) }
