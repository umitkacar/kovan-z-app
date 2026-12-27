package io.github.umitkacar.kovanz

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableIntStateOf
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** The second test runs behind the first one in the same process, as every class behind another one does. */
@RunWith(RobolectricTestRunner::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class WatcherOfComposeTest {
    @Test fun aWriteInTheLastMomentOfATest() {
        Robolectric.buildActivity(ComponentActivity::class.java).use { page ->
            page.setup().get().setContent {}
            assertTrue("it hears here, or this shows nothing", WatcherOfCompose.hears())
        }
        mutableIntStateOf(0).intValue = 1
    }

    @Test fun behindItTheNextOneIsHeard() = assertTrue(WatcherOfCompose.hears())
}
