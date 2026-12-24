plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Which commit a package is made of, with a + for a tree that was changed after it. Empty where nobody can say it.
val commit = runCatching {
    providers.exec { workingDir = rootDir; commandLine("git", "describe", "--always", "--abbrev=8", "--dirty=+", "--exclude=*"); isIgnoreExitValue = true }.standardOutput.asText.get().trim()
}.getOrDefault("")

android {
    namespace = "io.github.umitkacar.kovanz"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "io.github.umitkacar.kovanz"
        minSdk = 29
        targetSdk = 36
        // Every package that is installed anywhere has a higher code than the one before.
        versionCode = 4
        versionName = "0.4.0"
        buildConfigField("String", "COMMIT", "\"$commit\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures { compose = true; buildConfig = true }

    // The sample hive is one file for both apps: who is there and what she does, in both languages.
    sourceSets["main"].assets.directories.add("../../ios/KovanKit/Sources/KovanKit/Resources")
    // The music is the same files as in the iPhone app. The short sounds are there in a format that Android does not promise to play:
    // src/main/assets has them as FLAC (android/tools/sounds.py), and the iPhone's file of the same name stays out.
    sourceSets["main"].assets.directories.add("../../ios/KovanApp/Sounds")
    androidResources {
        noCompress += listOf("m4a", "flac")
        ignoreAssetsPatterns += fileTree("src/main/assets") { include("*.flac") }.map { "!${it.nameWithoutExtension}.m4a" }
    }

    // Beside a package from a store, and never in its place.
    buildTypes { debug { applicationIdSuffix = ".debug" } }

    lint {
        error += setOf("MissingTranslation", "ExtraTranslation", "HardcodedText", "MissingQuantity")
        checkDependencies = false
    }

    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    val compose = platform("androidx.compose:compose-bom:2026.11.01")
    implementation(compose)
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.compose.material3:material3")
    // The line to the computer. The same code runs on the phone and in the tests, which Android's own does not.
    implementation("com.squareup.okhttp3:okhttp:5.5.1")

    testImplementation(compose)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    // Only what a real Android has, such as its key store.
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}

// The tests read files outside the module: they run again when one of these changes.
tasks.withType<Test>().configureEach {
    val texts = rootDir.resolve("../ios/KovanApp/Localizable.xcstrings")
    val contract = rootDir.resolve("../tests/contract/v2")
    val sounds = rootDir.resolve("../ios/KovanApp/Sounds")
    inputs.files(texts, fileTree(contract), fileTree(sounds), fileTree("src/main")).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("kovanz.contract", contract.path)
    systemProperty("kovanz.sounds", sounds.path)
    systemProperty("kovanz.texts", texts.path)
    systemProperty("kovanz.main", file("src/main").path)
    // PairingTest starts the real kovan-app of this checkout with it. Without a KOVAN those tests are skipped.
    inputs.files(fileTree(rootDir.resolve("../server")) { include("**/*.py", "kovan-app") }).withPathSensitivity(PathSensitivity.RELATIVE)
    providers.environmentVariable("KOVAN_BIN").orNull?.let { inputs.property("kovan", it); systemProperty("kovanz.kovan", it) }
    systemProperty("kovanz.host", file("src/test/host.py").path)
}
