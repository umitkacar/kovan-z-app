plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.github.umitkacar.kovanz"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "io.github.umitkacar.kovanz"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures { compose = true }

    // The sample hive is one file for both apps: who is there and what she does, in both languages.
    sourceSets["main"].assets.directories.add("../../ios/KovanKit/Sources/KovanKit/Resources")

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
    inputs.files(texts, fileTree(contract), fileTree("src/main")).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("kovanz.contract", contract.path)
    systemProperty("kovanz.texts", texts.path)
    systemProperty("kovanz.main", file("src/main").path)
}
