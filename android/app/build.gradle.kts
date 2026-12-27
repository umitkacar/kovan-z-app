import groovy.json.JsonOutput
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.maven.MavenModule
import org.gradle.maven.MavenPomArtifact
import org.w3c.dom.Element

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Which commit a package is made of, with a + for a tree that was changed after it. Empty where nobody can say it.
val commit = runCatching {
    providers.exec { workingDir = rootDir; commandLine("git", "describe", "--always", "--abbrev=40", "--dirty=+", "--exclude=*"); isIgnoreExitValue = true }.standardOutput.asText.get().trim()
        // Eight letters in every folder: git itself takes more where many commits lie beside it.
        .let { it.take(8) + if (it.endsWith("+")) "+" else "" }
}.getOrDefault("")

// The version of the newest iPhone release whose features this app has whole, as the parity list shows.
val appVersion = "1.2.0"

// A repair of Android alone keeps the version and raises this by one. With a new version it is 0 again.
val appRepair = 0

// What Android compares: a repair is above its version and below the next one. Android takes no code above 2100000000.
val appCode = appVersion.split(".").map(String::toInt).let { (major, minor, patch) ->
    require(major <= 20 && minor < 1_000 && patch < 1_000 && appRepair in 0..99) { "$appVersion with repair $appRepair leaves no room for its code" }
    (major * 1_000_000 + minor * 1_000 + patch) * 100 + appRepair
}

android {
    namespace = "io.github.umitkacar.kovanz"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "io.github.umitkacar.kovanz"
        minSdk = 29
        targetSdk = 36
        versionCode = appCode
        versionName = appVersion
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
        // The libraries bring their words in eighty languages. The app has two.
        localeFilters += listOf("en", "tr")
        ignoreAssetsPatterns += fileTree("src/main/assets") { include("*.flac") }.map { "!${it.nameWithoutExtension}.m4a" }
    }

    buildTypes {
        // Beside a package from a store, and never in its place.
        debug { applicationIdSuffix = ".debug" }
        // What goes to a person. It comes out of the build without a signature: no key and no way to one stands here.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "keep.pro")
            // Android would write down the commit in its own way, and another one in a second folder of the same commit. The app says it under Settings.
            vcsInfo.include = false
        }
        // The release with the tests of a real Android beside it: -Ptested=trial. It is never given to anybody.
        create("trial") {
            initWith(getByName("release"))
            applicationIdSuffix = ".trial"
            matchingFallbacks += "release"
            proguardFile("trial.pro")
            testProguardFile("trial-tests.pro")
            // The key that the Android tools make on each computer for its own trials: an emulator takes nothing without one. With -Punsigned
            // it comes out without a signature, for a computer on which no key is made. The release above has none in either case.
            signingConfig = if (providers.gradleProperty("unsigned").isPresent) null else signingConfigs.getByName("debug")
        }
    }

    testBuildType = providers.gradleProperty("tested").getOrElse("debug")

    // The language of the app can be another one than that of the phone: both come with every package from a store.
    bundle { language { enableSplit = false } }
    // The list of the libraries in an APK is sealed for Google and is other bytes in every build. The app shows the list to everybody.
    dependenciesInfo { includeInApk = false }
    packaging {
        resources {
            // Terms that the licences page shows already, what only a debugger of coroutines reads, and what only full reflection of Kotlin reads.
            excludes += listOf("META-INF/**/LICENSE.txt", "DebugProbesKt.bin", "kotlin/**")
        }
    }

    lint {
        error += setOf("MissingTranslation", "ExtraTranslation", "HardcodedText", "MissingQuantity")
        checkDependencies = false
    }

    testOptions { unitTests.isIncludeAndroidResources = true }
}

// A list that names the places of a page in a crash. Compose writes such places only when it is told to, and the app does not tell it.
composeCompiler { includeComposeMappingFile = false }

/**
 * Everything in the package that others made, with its version and its terms, word for word: the page "Open source licences" shows it.
 * The parts are those that the build really takes, so nobody keeps a list, and a part whose terms are not known builds no app.
 */
abstract class Licences : DefaultTask() {
    /** "group:name:version", a tab, and the file. */
    @get:Internal abstract val parts: ListProperty<String>
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val files: ConfigurableFileCollection
    /**
     * A file for every licence, with its short name: what a part says in one word stands there in full. A licence that names its owner
     * lies in a folder "group.name" and is the text of that part alone: no other one is shown under a foreign name.
     */
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val terms: DirectoryProperty
    @get:OutputDirectory abstract val out: DirectoryProperty

    /** What lies in a part of another's and is not under its terms: the file, what it is, its licence, and where it comes from. */
    private val inside = mapOf("PublicSuffixDatabase.list" to listOf("Public Suffix List", "MPL-2.0", "https://publicsuffix.org/list/"))

    private fun short(name: String) = name.lowercase().replace(Regex("""\b(the|software|licen[sc]e|version)\b|[^a-z0-9.]+"""), " ").trim().replace(Regex(" +"), " ")
    private fun flat(text: String) = text.trim().replace(Regex("\\s+"), " ")
    private fun Element.child(name: String) = (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>().firstOrNull { it.tagName == name }
    private fun Element.word(name: String) = child(name)?.textContent?.trim().orEmpty()

    /**
     * What a part says about itself. Gradle has read it to find the part, and keeps both in one place: group, name, version, and a folder
     * for each file. There it is looked for first, because a build without a network gets no answer when it asks for it by name.
     */
    private fun pom(group: String, name: String, version: String): Element {
        val places = files.files.mapNotNull { it.parentFile?.parentFile?.parentFile?.parentFile?.parentFile }.distinct()
        val kept = places.flatMap { it.resolve("$group/$name/$version").listFiles().orEmpty().toList() }.map { it.resolve("$name-$version.pom") }.filter { it.isFile }.maxByOrNull { it.lastModified() }
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(kept ?: asked(group, name, version)).documentElement
    }

    private fun asked(group: String, name: String, version: String): File {
        val answers = project.dependencies.createArtifactResolutionQuery().forModule(group, name, version).withArtifacts(MavenModule::class.java, MavenPomArtifact::class.java).execute().components
        val files = answers.filterIsInstance<ComponentArtifactsResult>().flatMap { it.getArtifacts(MavenPomArtifact::class.java) }
        files.filterIsInstance<ResolvedArtifactResult>().firstOrNull()?.let { return it.file }
        val why = answers.filterIsInstance<UnresolvedComponentResult>().map { it.failure } + files.filterIsInstance<UnresolvedArtifactResult>().map { it.failure }
        error("$group:$name:$version does not say its licence: no pom. " + why.flatMap { failure -> generateSequence(failure) { it.cause }.mapNotNull { it.message } }.distinct().joinToString(" "))
    }

    /** The licences by name: its own, or those of the one it belongs to. */
    private fun licences(pom: Element): List<String> {
        val own = pom.child("licenses")?.getElementsByTagName("license")
        if (own != null && own.length > 0) return (0 until own.length).map { (own.item(it) as Element).word("name") }
        val parent = pom.child("parent") ?: return emptyList()
        return licences(pom(parent.word("groupId"), parent.word("artifactId"), parent.word("version")))
    }

    /** Every file in a part, also in the jar of an aar: its name and what it says. */
    private fun read(file: ZipInputStream, seen: (String, ByteArray) -> Unit) {
        generateSequence { file.nextEntry }.filterNot { it.isDirectory }.forEach { entry ->
            val name = entry.name.substringAfterLast('/')
            if (name.endsWith(".jar")) read(ZipInputStream(file.readBytes().inputStream()), seen)
            else if (name in inside || Regex("(?i)(licen[sc]e|notice|copying)([.-].*)?").matches(name) && !name.endsWith(".class")) seen(name, file.readBytes())
        }
    }

    @TaskAction fun write() {
        val home = terms.get().asFile
        val known = home.walkTopDown().filter { it.extension == "txt" }.associate { (it.parentFile.toRelativeString(home) to short(it.nameWithoutExtension)) to (it.nameWithoutExtension to it.readText()) }
        val texts = mutableListOf<String>()
        fun known(id: String, licence: String) = known[id.split(':').take(2).joinToString(".") to short(licence)] ?: known["" to short(licence)] ?: error("$id is under \"$licence\": put its text into android/licences")
        fun number(text: String) = texts.indexOf(text).takeIf { it >= 0 } ?: texts.size.also { texts += text }
        // All that is missing is named at once, and not one part in each build.
        val wrong = mutableListOf<String>()
        val found = parts.get().distinct().flatMap { line -> try {
            val (id, file) = line.split('\t')
            val (group, artifact, version) = id.split(':')
            val own = mutableListOf<String>()
            val others = mutableListOf<List<String>>()
            ZipInputStream(File(file).inputStream().buffered()).use { zip -> read(zip) { name, bytes -> inside[name]?.let { others += it } ?: String(bytes).let { if (it.isNotBlank() && it !in own) own += it } } }
            val pom = pom(group, artifact, version)
            val named = licences(pom).map { known(id, it) }
            if (named.isEmpty()) error("$id does not say its licence")
            // A part that brings the text itself is shown with its own, not with ours beside it.
            val missing = named.map { it.second }.filter { text -> own.none { flat(it).startsWith(flat(text).take(120)) } }
            val name = pom.word("name").takeUnless { it.isEmpty() || "\${" in it } ?: artifact
            listOf(mapOf("name" to name, "id" to "$group:$artifact", "version" to version, "licence" to named.joinToString(", ") { it.first }, "from" to pom.word("url"), "texts" to (missing + own).map(::number))) +
                others.map { (what, licence, from) -> known("$what in $id", licence).let { mapOf("name" to what, "id" to "$group:$artifact", "version" to version, "licence" to it.first, "from" to from, "texts" to listOf(number(it.second))) } }
        } catch (e: IllegalStateException) { wrong += e.message.orEmpty(); emptyList<Map<String, Any>>() } }.sortedBy { "${it["name"]} ${it["id"]}".lowercase() }
        if (wrong.isNotEmpty()) error(wrong.joinToString("\n"))
        out.get().asFile.run { deleteRecursively(); mkdirs(); resolve("licences.json").writeText(JsonOutput.toJson(mapOf("texts" to texts, "parts" to found))) }
    }
}

androidComponents.onVariants { variant ->
    val name = variant.name.replaceFirstChar(Char::uppercase)
    val taken = variant.runtimeConfiguration.incoming
    val licences = tasks.register<Licences>("write${name}Licences") {
        parts = taken.artifacts.resolvedArtifacts.map { all -> all.map { "${it.id.componentIdentifier.displayName}\t${it.file}" } }
        files.from(taken.artifacts.artifactFiles)
        terms = rootDir.resolve("licences")
    }
    variant.sources.assets!!.addGeneratedSourceDirectory(licences, Licences::out)
    // The same question on another road, for LicencesPageTest: what was chosen, not which files came. A name that only points to another one has nothing in it.
    val chosen = provider {
        taken.resolutionResult.allComponents.filter { it.id is ModuleComponentIdentifier && it.variants.none { v -> v.externalVariant.isPresent || v.attributes.keySet().any { a -> a.name == "org.gradle.category" && "${v.attributes.getAttribute(a)}".endsWith("platform") } } }
            .map { it.id.displayName }.sorted().joinToString(" ")
    }
    tasks.withType<Test>().configureEach {
        if (this.name != "test${name}UnitTest") return@configureEach
        inputs.property("parts", chosen)
        doFirst { systemProperty("kovanz.parts", chosen.get()) }
    }
}

dependencies {
    val compose = platform("androidx.compose:compose-bom:2026.11.01")
    implementation(compose)
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.compose.material3:material3")
    // The line to the computer. The same code runs on the phone and in the tests, which Android's own does not.
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    // The pairing code: the camera, and what reads the code on the phone itself. Neither needs a service of Google's.
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("com.google.zxing:core:3.6.0")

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
    // Robolectric closes a file as Android does, by the number that Java keeps to itself. Without this the picture of a PDF page cannot be read in a test.
    jvmArgs("--add-opens=java.base/jdk.internal.access=ALL-UNNAMED")
    systemProperty("kovanz.contract", contract.path)
    systemProperty("kovanz.sounds", sounds.path)
    systemProperty("kovanz.texts", texts.path)
    systemProperty("kovanz.main", file("src/main").path)
    // PairingTest starts the real kovan-app of this checkout with it. Without a KOVAN those tests are skipped.
    inputs.files(fileTree(rootDir.resolve("../server")) { include("**/*.py", "kovan-app") }).withPathSensitivity(PathSensitivity.RELATIVE)
    providers.environmentVariable("KOVAN_BIN").orNull?.let { inputs.property("kovan", it); systemProperty("kovanz.kovan", it) }
    systemProperty("kovanz.host", file("src/test/host.py").path)
}
