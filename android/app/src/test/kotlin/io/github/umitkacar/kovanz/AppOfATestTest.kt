package io.github.umitkacar.kovanz

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Two tests that say the same: whichever comes second would find the application of the first one. */
@RunWith(RobolectricTestRunner::class)
class AppOfATestTest {
    class Model(app: Application) : AndroidViewModel(app)

    private fun hasItsOwn() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertSame(app, AndroidViewModelFactory.getInstance(app).create(Model::class.java).getApplication<Application>())
    }

    @Test fun aModelWorksInTheAppOfItsTest() = hasItsOwn()
    @Test fun andSoDoesTheOneOfTheNextTest() = hasItsOwn()
}
