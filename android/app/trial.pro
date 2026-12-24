# Only for the package that the tests of a real Android run against. They call the app and Kotlin by name and bring neither along, so both
# stay whole here. The other libraries, the pictures and the texts are shrunk as in the release; the app's own code is not, and only a walk
# through the release itself says that it works there.
-keep class io.github.umitkacar.kovanz.** { *; }
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
