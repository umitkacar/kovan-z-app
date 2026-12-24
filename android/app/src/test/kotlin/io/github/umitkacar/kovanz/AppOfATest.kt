package io.github.umitkacar.kovanz

import android.app.Application
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory

/**
 * Each test has an application of its own, with its own folders. androidx keeps the first one that it sees in a static field and gives it to every
 * model that an activity asks for: from the second test on, the app would work in the folders of the first, and a test that looks into its own finds
 * nothing. So a new application takes the place of the old one there. robolectric.properties names this class for all tests.
 */
class AppOfATest : Application() {
    override fun onCreate() {
        super.onCreate()
        AndroidViewModelFactory::class.java.getDeclaredField("_instance").apply { isAccessible = true }.set(null, null)
    }
}
