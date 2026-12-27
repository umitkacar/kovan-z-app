# Only for the package with the tests themselves, which is never shrunk. The libraries of the tests name these two notes of a checker of code.
# Their own package leaves the notes out, and nothing calls them while a test runs.
-dontwarn com.google.errorprone.annotations.CanIgnoreReturnValue
-dontwarn com.google.errorprone.annotations.MustBeClosed
