# Only for the package that the tests of a real Android run against. They call the app and Kotlin by name and bring neither along, so both
# stay whole here. The other libraries, the pictures and the texts are shrunk as in the release; the app's own code is not, and only a walk
# through the release itself says that it works there.
-keep class io.github.umitkacar.kovanz.** { *; }
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }

# A library that is in the app is left out of the package with the tests. So what the tests and their runner call in one has to be here,
# also where the app itself does without it. A name that is missing ends the run with NoSuchMethodError or NoClassDefFoundError.
-keep class androidx.tracing.Trace { *; }
-keep class androidx.concurrent.futures.** { *; }
-keep interface com.google.common.util.concurrent.ListenableFuture { *; }
-keep class androidx.lifecycle.Lifecycle { *; }
-keep class androidx.lifecycle.Lifecycle$State { *; }
-keep class androidx.activity.ComponentActivity { androidx.lifecycle.Lifecycle getLifecycle(); }
-keep class androidx.compose.ui.geometry.** { *; }
