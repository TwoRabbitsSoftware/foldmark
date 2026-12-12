// SPDX-License-Identifier: AGPL-3.0-or-later

import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// ---- The release build for Play (docs/release/README.md). The release signing key is never in the repository: FOLDMARK_RELEASE_SIGNING names a properties file (storeFile, storePassword, keyAlias,
// keyPassword), as FOLDMARK_TEST_SIGNING does for the phoneTest build. WITHOUT it a release bundle or APK is never built, and never signed with the debug key: the build stops with the message below, before any work.
val releaseSigningFile: File? = System.getenv("FOLDMARK_RELEASE_SIGNING")?.takeIf { it.isNotBlank() }?.let { file(it) }
val releaseKeys: Properties? = releaseSigningFile?.takeIf { it.isFile }?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
val releaseSigningProblem: String? = when {
    releaseSigningFile == null -> "the environment variable FOLDMARK_RELEASE_SIGNING is not set"
    !releaseSigningFile.isFile -> "FOLDMARK_RELEASE_SIGNING names a file that does not exist"
    else -> {
        val missing = listOf("storeFile", "storePassword", "keyAlias", "keyPassword").firstOrNull { releaseKeys?.getProperty(it).isNullOrBlank() }
        when {
            missing != null -> "the signing properties file has no value for $missing"
            !file(releaseKeys!!.getProperty("storeFile")).isFile -> "the keystore named by storeFile in the signing properties file does not exist"
            else -> null
        }
    }
}
// Play takes a versionCode only once, so it goes up on every upload: -PfoldmarkVersionCode=<n> (default 1); the name is -PfoldmarkVersionName=<text> (default 0.9.0).
val releaseVersionCode: Int = providers.gradleProperty("foldmarkVersionCode").map {
    it.toIntOrNull()?.takeIf { n -> n in 1..2_100_000_000 } ?: throw GradleException("-PfoldmarkVersionCode must be a whole number from 1 up (Play's limit is 2100000000), not '$it'")
}.getOrElse(1)
val releaseVersionName: String = providers.gradleProperty("foldmarkVersionName").getOrElse("0.9.0")

// True only when the team asks for the instrumented tests on the shrunk phoneTest build: -PfoldmarkTestedBuildType=phoneTest (docs/testing/device-cloud.md, scripts\testlab-run.ps1 -BuildType phoneTest).
val testedPhoneTest: Boolean = providers.gradleProperty("foldmarkTestedBuildType").orNull == "phoneTest"

android {
    namespace = "com.tworabbitssoftware.foldmark"
    // The NDK that built the engine's own library (engine/mupdf, the same pinned version): the app's packaging strips the native libraries with it. Without it the app finds no NDK, ships
    // libfoldmark_purge.so unstripped, and that copy carries the build computer's paths in its debug information (tk-ae236818f2aa).
    ndkVersion = "29.0.14206865"

    defaultConfig {
        // To confirm with the operator before the first Play upload: Play never lets it change afterwards.
        applicationId = "com.tworabbitssoftware.foldmark"
        minSdk = 29
        targetSdk = 36
        versionCode = releaseVersionCode
        versionName = releaseVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The launcher label comes from this placeholder so that the test build type can show another name.
        manifestPlaceholders["appLabel"] = "@string/app_name"
        // Only the two 64-bit ABIs ship: their MuPDF libraries are 16 KB aligned, the 32-bit ones are not.
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    signingConfigs {
        if (releaseSigningProblem == null) {
            create("foldmarkRelease") {
                storeFile = file(releaseKeys!!.getProperty("storeFile"))
                storePassword = releaseKeys.getProperty("storePassword")
                keyAlias = releaseKeys.getProperty("keyAlias")
                keyPassword = releaseKeys.getProperty("keyPassword")
            }
        }
        // The signing key for the operator's phone builds is never in the repository. FOLDMARK_TEST_SIGNING names a properties file
        // (storeFile, storePassword, keyAlias, keyPassword); without it the test build is signed with the debug key and a warning is printed.
        val signingFile = System.getenv("FOLDMARK_TEST_SIGNING")?.takeIf { it.isNotBlank() }?.let { file(it) }
        if (signingFile != null && signingFile.isFile) {
            val keys = Properties().apply { signingFile.inputStream().use { load(it) } }
            create("foldmarkTest") {
                storeFile = file(keys.getProperty("storeFile"))
                storePassword = keys.getProperty("storePassword")
                keyAlias = keys.getProperty("keyAlias")
                keyPassword = keys.getProperty("keyPassword")
            }
        } else {
            logger.warn(
                "WARNING: the phoneTest build type is signed with the DEBUG key, because the environment variable FOLDMARK_TEST_SIGNING " +
                    "is " + (if (signingFile == null) "not set" else "set but its file does not exist") +
                    ". Such an APK is for emulators only; the lead builds the properly signed one.",
            )
        }
    }

    buildTypes {
        release {
            // R8 and resource shrinking are on. Signed with the release key from FOLDMARK_RELEASE_SIGNING only (null without it: the guard at the end of this file stops every release package task, so the debug key is never used).
            isMinifyEnabled = true
            isShrinkResources = true
            // proguard-release-rules.pro strips Log.v, Log.d and Log.i of the RELEASE build only (the diagnostic lines, among them FOLDMARK-HANDLE, are for debug and phoneTest builds; Log.w and Log.e stay).
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro", "proguard-release-rules.pro")
            signingConfig = signingConfigs.findByName("foldmarkRelease")
        }
        // The build for the operator's phone (the name "test" is refused by Android Gradle Plugin: build type names cannot start with "test"): the release build (R8 and resource shrinking exactly as release), installable beside a
        // future Play build, and easy to tell apart (another application id and the label "Foldmark (test)").
        create("phoneTest") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            // not the release's own signing and not its log stripping: the operator's phone build keeps the diagnostic lines (and has its own key below)
            signingConfig = null
            setProguardFiles(listOf(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro"))
            // ".phonetest", not ".test": the test APK of the debug build is "<debug id>.test", and the two must not be the same package on a shared emulator.
            applicationIdSuffix = ".phonetest"
            versionNameSuffix = "-test"
            // Debuggable ONLY when the team asks for the instrumented tests on this build (-PfoldmarkTestedBuildType=phoneTest; tk-b4cc88c04f57): MainActivity reads the tests' open-a-file extra only in a
            // debuggable build (a security rule that stays as it is), so without this no test that opens a fixture can run on the tested build. The phoneTest APK the testers get (no property) and the
            // release are not debuggable. Memory and render-cost numbers are not taken from the tested build: a debuggable app runs a little slower.
            isDebuggable = testedPhoneTest
            // Resources are not shrunk in that tested build either: HelpScreensTest reads every help, about and licence string by name (R.string, by reflection), and the resource shrinker had
            // removed the ones the app never shows (the third start on the emulator: Resources$NotFoundException). The testers' APK and the release are shrunk as before.
            isShrinkResources = !testedPhoneTest
            // Only used when the instrumented tests run against this build type: the few app classes the tests call by name. MuPDF and the
            // engine service get no extra rule here, so what R8 does to them is what the phone gets.
            testProguardFiles("proguard-test-rules.pro")
            // The app itself is shrunk with the same extra rules in that run, so the test runner finds what it needs (never in the phone build).
            if (testedPhoneTest) proguardFiles("proguard-test-rules.pro")
            manifestPlaceholders["appLabel"] = "Foldmark (test)"
            signingConfig = signingConfigs.findByName("foldmarkTest") ?: signingConfigs.getByName("debug")
        }
    }

    // Normally the instrumented tests run against the debug build. To run them against the R8-shrunk phoneTest build (once, to see that R8
    // did not break the engine process or MuPDF's native code), pass -PfoldmarkTestedBuildType=phoneTest (see scripts/quality/README or the work order).
    testBuildType = providers.gradleProperty("foldmarkTestedBuildType").getOrElse("debug")

    sourceSets {
        // The INV-1 rows are shared with the unit tests in :data:save: one set of rows, run against an in-memory provider and against a provider in its own process.
        getByName("androidTest").kotlin.directories.add("../testing/scenarios/kotlin")
        // NFR-14's "Refresh request" line, for the instrumented tests only (shown when a test asks): compiled into the debug and phoneTest builds. The release build has an empty function instead
        // (src/release), so the line's words are not in the store bundle.
        getByName("debug").kotlin.directories.add("src/diagnostic/kotlin")
        getByName("phoneTest").kotlin.directories.add("src/diagnostic/kotlin")
        // Only when the team asks for the instrumented tests on the shrunk phoneTest build (-PfoldmarkTestedBuildType=phoneTest): the test helpers that live in src/debug (the picker host and stand-in
        // screens, the two motion hosts, the MuPDF worker service, the hang dump text) and their manifest entries are compiled into that build too, because the tests name them. WITHOUT the property
        // the phoneTest build (the operator's phone, the testers) and the release build carry none of them.
        if (testedPhoneTest) {
            getByName("phoneTest") {
                kotlin.directories.add("src/debug/kotlin")
                manifest.srcFile("src/debug/AndroidManifest.xml")
            }
        }
    }

    buildFeatures {
        compose = true
        // BuildConfig.BUILD_TYPE: FoldmarkApp turns FailureLog's whole exceptions on for every build type but release
        buildConfig = true
    }

    packaging {
        jniLibs {
            // Keep the native libraries uncompressed and page aligned inside the APK (16 KB devices).
            useLegacyPackaging = false
        }
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:session"))
    implementation(project(":engine:api"))
    implementation(project(":engine:mupdf"))
    implementation(project(":data:files"))
    implementation(project(":data:save"))
    implementation(project(":feature:home"))
    implementation(project(":data:store"))
    implementation(project(":feature:recovery"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:forms"))
    implementation(project(":feature:ink"))
    implementation(project(":feature:sign"))
    implementation(project(":feature:tooloptions"))
    implementation(project(":feature:viewer"))
    implementation(project(":feature:search"))
    implementation(project(":ui:design"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)

    // Debug builds and tests only: the stand-in picker and the shared test PDFs.
    debugImplementation(project(":testing:fakeprovider"))
    debugImplementation(libs.compose.ui.test.manifest)
    debugImplementation(libs.mupdf.fitz) // MuPdfWorkerService: MuPDF for the tests that use it themselves, in a process of their own
    // The same three for the shrunk phoneTest build, only when the instrumented tests are asked to run on it (see the source set above): the picker and fake documents providers, the test activity
    // of the Compose tests, and MuPDF for the worker service. Never in the phoneTest build the testers get, never in release.
    if (testedPhoneTest) {
        add("phoneTestImplementation", project(":testing:fakeprovider"))
        add("phoneTestImplementation", libs.compose.ui.test.manifest)
        add("phoneTestImplementation", libs.mupdf.fitz)
    }

    testImplementation(libs.junit)

    androidTestImplementation(project(":testing:fixtures"))
    androidTestImplementation(libs.mupdf.fitz)
    androidTestImplementation(libs.androidx.window) // the fold's bounds, for the book posture test
    androidTestImplementation(project(":testing:fakeprovider"))
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.compose.ui.test.accessibility)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.kotlinx.coroutines.android)
}

// The list of libraries on the licence screen comes from the build (F-87, WO-14): for every build (debug, release, phoneTest) the task below walks the REAL runtime
// classpath, looks each library up in library-licences.txt, and writes assets/licenses/libraries.txt into that build. A library with no recorded licence fails the build,
// so a new library cannot reach the phone without its licence being read and recorded. The full texts are in src/main/assets/licenses.
abstract class LibraryLicencesTask : DefaultTask() {
    /** "group:name:version" of every library of the runtime classpath, in any order. */
    @get:Input abstract val libraries: ListProperty<String>

    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val mapping: RegularFileProperty

    /**
     * Where font files can be (F-87: the licence screen lists a font only when its file is in the app): every file in the assets of every source set of every module (`src/ * /assets`), and every file in a font
     * folder of every source set (`src/ * /res/font*`, qualified folders such as `font-v26` included), as paths. Classified by the task.
     */
    @get:Input abstract val assetPaths: ListProperty<String>

    @get:Input abstract val fontFolderPaths: ListProperty<String>

    /** Every file in a raw folder of every source set (`src/ * /res/raw*`): `Font(R.raw.x)` loads a font from there, so a font file may be in it too. */
    @get:Input abstract val rawPaths: ListProperty<String>

    /** The repository's folder, to open the files named above (the first bytes of a file say whether it is a font, whatever its name). */
    @get:Input abstract val repositoryRoot: Property<String>

    /** The files named above, as inputs: a font put into a file with another name changes the task's inputs too. */
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val candidateFiles: ConfigurableFileCollection

    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val fontMapping: RegularFileProperty

    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    /**
     * Whether the first bytes of a file ([head], at most 64 of them, of a file [length] bytes long) are a font's: an sfnt (TrueType 00 01 00 00 with a sane table count, OpenType "OTTO", "true", "typ1", a collection "ttcf"),
     * a web font ("wOFF", "wOF2"), a Type 1 font ("%!PS-AdobeFont", "%!FontType1", or a PFB: 0x80 0x01, a first segment that fits in the file and starts with "%!"), a bare CFF font (header 1.0, size 4), or an Embedded OpenType file ("LP" at byte 34, and a header whose size is the
     * file's length and whose version is one of the three).
     * The font scan asks this of every file in the assets, a font folder and a raw folder, so a font renamed to "logo.dat" is still a font (F-87).
     */
    fun looksLikeFont(head: ByteArray, length: Long): Boolean {
        fun at(i: Int) = if (i < head.size) head[i].toInt() and 0xFF else -1
        fun tag(i: Int) = if (i + 4 <= head.size) String(head, i, 4, Charsets.ISO_8859_1) else ""
        val first = tag(0)
        if (first in setOf("OTTO", "true", "typ1", "ttcf", "wOFF", "wOF2")) return true
        if (at(0) == 0 && at(1) == 1 && at(2) == 0 && at(3) == 0 && length >= 12) { val tables = (at(4) shl 8) or at(5); return tables in 1..64 }
        val text = String(head, Charsets.ISO_8859_1)
        if (text.startsWith("%!PS-AdobeFont") || text.startsWith("%!FontType1")) return true
        // a PFB: the 0x80 0x01 mark, then the length of the first segment (4 bytes, little-endian) that fits in the file, and a segment that starts with "%!" (two bytes are not enough: a binary can start with them)
        if (at(0) == 0x80 && at(1) == 0x01 && at(6) == '%'.code && at(7) == '!'.code) {
            val segment = at(2).toLong() or (at(3).toLong() shl 8) or (at(4).toLong() shl 16) or (at(5).toLong() shl 24)
            if (segment >= 2 && 6 + segment <= length) return true
        }
        if (at(0) == 1 && at(1) == 0 && at(2) == 4 && at(3) in 1..4 && at(4) == 0 && at(5) == 1) return true
        // an EOT: the "LP" mark at byte 34, and a header that adds up: EOTSize (bytes 0 to 3, little-endian) is the file's length, Version (bytes 8 to 11) is 0x00010000, 0x00020001 or 0x00020002
        if (head.size >= 36 && at(34) == 0x4C && at(35) == 0x50 && length >= 36) {
            val eotSize = at(0).toLong() or (at(1).toLong() shl 8) or (at(2).toLong() shl 16) or (at(3).toLong() shl 24)
            val version = at(8).toLong() or (at(9).toLong() shl 8) or (at(10).toLong() shl 16) or (at(11).toLong() shl 24)
            if (eotSize == length && version in setOf(0x00010000L, 0x00020001L, 0x00020002L)) return true
        }
        return false
    }

    @TaskAction
    fun write() {
        val rules = mapping.get().asFile.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { line ->
            val parts = line.split("=", limit = 2)
            require(parts.size == 2) { "library-licences.txt: not a 'name = licence' line: $line" }
            parts[0].trim() to parts[1].trim()
        }
        val known = setOf("apache-2.0", "agpl-3.0")
        for ((prefix, licence) in rules) require(licence in known) { "library-licences.txt: unknown licence '$licence' for $prefix" }
        val lines = ArrayList<String>()
        val missing = ArrayList<String>()
        for (entry in libraries.get().distinct().sorted()) {
            val (group, name, version) = entry.split(":")
            val rule = rules.filter { (prefix, _) -> "$group:$name".startsWith(prefix) }.maxByOrNull { it.first.length }
            if (rule == null) missing += entry else lines += "$group:$name\t$version\t${rule.second}"
        }
        if (missing.isNotEmpty()) {
            throw GradleException("No licence is recorded for these libraries; read each one's POM and add it to app/library-licences.txt:\n  " + missing.joinToString("\n  "))
        }
        // the fonts: every font file must be named in a row of font-licences.txt (the WHOLE file name, any case; a name that only starts like one is another font); the ids found are what the licence screen lists
        val fontExtensions = setOf("ttf", "otf", "ttc", "otc", "woff", "woff2", "eot", "pfb", "pfa", "cff", "dfont")
        fun extensionOf(path: String) = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        val rowOfName = HashMap<String, String>()
        for (line in fontMapping.get().asFile.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }) {
            val parts = line.split("=", limit = 2)
            require(parts.size == 2) { "font-licences.txt: not an 'id = file name ; file name' line: $line" }
            for (name in parts[1].split(";").map { it.trim() }.filter { it.isNotEmpty() }) rowOfName[name.lowercase()] = parts[0].trim()
        }
        val fontsFound = sortedSetOf<String>()
        val fontsWithoutRow = ArrayList<String>()
        // a font folder holds fonts (and the XML descriptors of font families): anything else in it is refused
        val notFonts = fontFolderPaths.get().filter { extensionOf(it) !in fontExtensions && extensionOf(it) != "xml" }
        if (notFonts.isNotEmpty()) {
            throw GradleException("A file that is not a known font is in a font folder (res/font*); a font folder holds fonts and font family XML only:\n  " + notFonts.sorted().joinToString("\n  "))
        }
        // a font is a file with a font extension OR one whose first bytes are a font's, in the assets, in a font folder or in a raw folder (the name can say anything, and Font(R.raw.x) reads a raw file)
        val root = File(repositoryRoot.get())
        fun isFontByBytes(path: String): Boolean {
            val file = File(root, path)
            if (!file.isFile) return false
            return file.inputStream().use { input ->
                val head = input.readNBytes(64)
                looksLikeFont(head, file.length())
            }
        }
        val allPaths = (assetPaths.get() + fontFolderPaths.get() + rawPaths.get()).distinct()
        for (path in allPaths.filter { extensionOf(it) in fontExtensions || isFontByBytes(it) }) {
            val row = rowOfName[path.substringAfterLast('/').lowercase()]
            if (row == null) fontsWithoutRow += path else fontsFound += row
        }
        if (fontsWithoutRow.isNotEmpty()) {
            throw GradleException("A font file is in the app with no licence row (a row names the WHOLE file name); add it to app/font-licences.txt and to LicenceCatalogue, with its licence text in assets/licenses:\n  " + fontsWithoutRow.sorted().joinToString("\n  "))
        }
        val out = outputDir.get().asFile.resolve("licenses").apply { mkdirs() }
        out.resolve("libraries.txt").writeText(lines.joinToString("\n", postfix = "\n"))
        out.resolve("fonts.txt").writeText(fontsFound.joinToString("\n", postfix = if (fontsFound.isEmpty()) "" else "\n"))
    }
}

fun librariesOf(root: ResolvedComponentResult): List<String> {
    val seen = HashSet<ResolvedComponentResult>()
    val found = ArrayList<String>()
    fun walk(component: ResolvedComponentResult) {
        if (!seen.add(component)) return
        val id = component.id
        if (id is ModuleComponentIdentifier) found += "${id.group}:${id.module}:${id.version}"
        for (dependency in component.dependencies) if (dependency is ResolvedDependencyResult) walk(dependency.selected)
    }
    walk(root)
    return found
}

extensions.getByType<ApplicationAndroidComponentsExtension>().onVariants { variant ->
    val task = tasks.register<LibraryLicencesTask>("generate${variant.name.replaceFirstChar { it.uppercase() }}LibraryLicences") {
        libraries.set(variant.runtimeConfiguration.incoming.resolutionResult.rootComponent.map { librariesOf(it) })
        mapping.set(layout.projectDirectory.file("library-licences.txt"))
        fontMapping.set(layout.projectDirectory.file("font-licences.txt"))
        // every source set (main, debug, release, phoneTest, ...) of every module; the paths are read every time the build is configured, so a font file added anywhere changes the task's input
        fun filesOf(pattern: String) = rootProject.allprojects.flatMap { module ->
            module.fileTree(module.projectDir.resolve("src")) { include(pattern) }.files.map { it.relativeTo(rootProject.projectDir).invariantSeparatorsPath }
        }
        assetPaths.set(filesOf("*/assets/**"))
        fontFolderPaths.set(filesOf("*/res/font*/**"))
        rawPaths.set(filesOf("*/res/raw*/**"))
        repositoryRoot.set(rootProject.projectDir.absolutePath)
        candidateFiles.from(rootProject.allprojects.map { module -> module.fileTree(module.projectDir.resolve("src")) { include("*/assets/**", "*/res/font*/**", "*/res/raw*/**") } })
    }
    variant.sources.assets?.addGeneratedSourceDirectory(task, LibraryLicencesTask::outputDir)
}

// ---- The release guard and bundletool (docs/release/README.md).
// Without the release key no release bundle or APK is built: it stops here, before R8 has run for minutes, with a message that names what to do and holds no secret.
gradle.taskGraph.whenReady {
    val releasePackaging = setOf("bundleRelease", "assembleRelease", "packageRelease", "packageReleaseBundle", "signReleaseBundle")
    if (releaseSigningProblem != null && allTasks.any { it.path.startsWith(":app:") && it.name in releasePackaging }) {
        throw GradleException(
            "The release build needs the release signing key, and $releaseSigningProblem. Set FOLDMARK_RELEASE_SIGNING to the path of a properties file with " +
                "storeFile, storePassword, keyAlias and keyPassword (the key is never in the repository: docs/release/README.md). A release is never signed with the debug key.",
        )
    }
}

// bundletool, of the version the Android Gradle plugin itself uses (its checksum is pinned in gradle/verification-metadata.xml), to check a bundle: scripts/release/build-release-bundle.ps1 runs
//   gradlew :app:bundletool --args="validate --bundle=<file>"   and   --args="dump manifest --bundle=<file>"
// bundletool's Maven artifact is not its self-contained jar (the review rq-b230564b8af5's MIN-1): its device commands (install-apks, get-device-spec) need the Kotlin standard library, so the
// build's own (pinned) one is on its classpath, and build-apks cannot extract its own aapt2, so the task passes the SDK's. It also passes the SDK's adb to the device commands.
//   gradlew :app:bundletool --args="build-apks --bundle=<aab> --output=<apks> --ks=<keystore> ..."   then   --args="install-apks --apks=<apks> --device-id=emulator-5554"
val bundletoolClasspath: Configuration = configurations.create("bundletoolClasspath")
dependencies {
    bundletoolClasspath(libs.bundletool)
    bundletoolClasspath(libs.kotlin.stdlib)
}
val bundletoolSdk = extensions.getByType<ApplicationAndroidComponentsExtension>().sdkComponents.sdkDirectory
val onWindows = System.getProperty("os.name").startsWith("Windows")
tasks.register<JavaExec>("bundletool") {
    group = "release"
    description = "Runs bundletool: pass its arguments with --args (e.g. --args=\"validate --bundle=app.aab\")."
    classpath = bundletoolClasspath
    mainClass.set("com.android.tools.build.bundletool.BundleToolMain")
    val aapt2 = bundletoolSdk.map { it.file("build-tools/${android.buildToolsVersion}/aapt2" + if (onWindows) ".exe" else "").asFile }
    val adb = bundletoolSdk.map { it.file("platform-tools/adb" + if (onWindows) ".exe" else "").asFile }
    doFirst {
        val given = args.orEmpty()
        val tool = when {
            given.firstOrNull() == "build-apks" && given.none { it.startsWith("--aapt2") } -> "--aapt2" to aapt2.get()
            given.firstOrNull() in setOf("install-apks", "get-device-spec") && given.none { it.startsWith("--adb") } -> "--adb" to adb.get()
            else -> null
        }
        if (tool != null) {
            if (!tool.second.isFile) throw GradleException("bundletool ${given.first()} needs ${tool.first}, and the SDK has no ${tool.second}")
            args = given + "${tool.first}=${tool.second.absolutePath}"
        }
    }
}
