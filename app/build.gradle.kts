import com.android.build.api.artifact.SingleArtifact
import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.ByteArrayOutputStream
import java.util.Properties
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.google.services)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.roborazzi)
}

// The Play upload key (docs/RELEASE.md). The file is never in git; without it the release build is unsigned and every
// other build works as before.
val uploadKey: Properties? =
    providers.fileContents(rootProject.layout.projectDirectory.file("keystore.properties")).asText.orNull
        ?.let { text -> Properties().apply { load(text.reader()) } }

fun Properties.required(name: String): String =
    getProperty(name)?.takeIf { it.isNotBlank() } ?: error("keystore.properties: no $name (docs/RELEASE.md)")

/** The address of a public page of the app from `gradle.properties`, as a Java literal; empty when there is none. */
fun publicPage(property: String): String {
    val url = providers.gradleProperty(property).getOrElse("").trim()
    require(url.isEmpty() || url.startsWith("https://") && url.none { it == '"' || it == '\\' || it.isWhitespace() }) {
        "$property is not an https address: $url"
    }
    return "\"$url\""
}

android {
    namespace = "familyhub.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = providers.gradleProperty("fh.applicationId").get()
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "PRIVACY_URL", publicPage("fh.privacyUrl"))
        buildConfigField("String", "SUPPORT_URL", publicPage("fh.supportUrl"))
    }

    androidResources {
        // The system's per-app language list, from the values-* folders (res/resources.properties names the default).
        generateLocaleConfig = true
        // The app's own languages (English and the values-* folders). Without the filter the libraries' translations add
        // dozens more, and a phone whose first language is one of those gets English instead of its next one.
        localeFilters += listOf("en", "ar", "b+zh+Hans", "b+zh+Hant", "de", "es", "fr", "it", "nl", "pl", "pt-rBR", "tr", "uk")
        // The libraries name their Chinese by region, not by script: without these their own texts stay English.
        localeFilters += listOf("zh-rCN", "zh-rHK", "zh-rTW")
    }

    signingConfigs {
        uploadKey?.let { key ->
            create("upload") {
                storeFile = rootProject.file(key.required("storeFile"))
                storePassword = key.required("storePassword")
                keyAlias = key.required("keyAlias")
                keyPassword = key.required("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("upload")
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        // Robolectric reads the app's resources.
        unitTests.isIncludeAndroidResources = true
        managedDevices {
            localDevices {
                // The device of the UI scenarios (src/androidTest): `:app:api34DebugAndroidTest`. A full AOSP image, not
                // an automated-test one: the keyboard scenarios measure the system's own keyboard.
                create("api34") {
                    device = "Pixel 6"
                    apiLevel = 34
                    systemImageSource = "aosp"
                }
            }
        }
    }
}

// Firebase's settings (app/google-services.json) are never in git. Without the file the app builds all the same: there is
// no Firebase app in it, so the phone has no push token and registers without one.
googleServices {
    missingGoogleServicesStrategy = MissingGoogleServicesStrategy.IGNORE
}

roborazzi {
    // The golden screenshots are committed, so they live next to the tests, not under build/.
    outputDir.set(layout.projectDirectory.dir("src/testDebug/screenshots"))
}

/**
 * Fails when the languages of the built APK are not exactly the app's own: English plus the values-* folders that have
 * strings. It reads the APK because `localeFilters` is applied only when the resources are linked. Russian is not a
 * language of this app.
 */
abstract class CheckApkLanguages : DefaultTask() {
    @get:InputDirectory
    abstract val apkDirectory: DirectoryProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val stringFiles: ConfigurableFileCollection

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val aapt2: RegularFileProperty

    @get:Inject
    abstract val exec: ExecOperations

    @TaskAction
    fun check() {
        // A language qualifier as aapt2 prints it: `uk`, `pt-rBR`, `b+zh+Hans`. `car` is a UI mode, not a language.
        val language = Regex("""^(?:mcc\d+-)?(?:mnc\d+-)?(b\+[A-Za-z0-9+]+|(?!car\b)[a-z]{2,3}(?:-r(?:[A-Z]{2}|\d{3}))?)(?:-|$)""")
        val own = stringFiles.files.map { it.parentFile.name.removePrefix("values").removePrefix("-") }
            .mapNotNull { if (it.isEmpty()) "en" else language.find(it)?.groupValues?.get(1) }
            .toSet()
        check("ru" !in own) { "The app has no Russian localization: remove values-ru" }

        val apks = apkDirectory.get().asFile.walk().filter { it.extension == "apk" }.toList()
        check(apks.isNotEmpty()) { "No APK in ${apkDirectory.get()}" }
        for (apk in apks) {
            val output = ByteArrayOutputStream()
            exec.exec {
                commandLine(aapt2.get().asFile.path, "dump", "configurations", apk.path)
                standardOutput = output
            }
            val built = output.toString().lineSequence()
                .mapNotNull { language.find(it.trim())?.groupValues?.get(1) }
                .toSet()
            // A regional variant of a language of ours (`fr-rCA`, `zh-rTW`) is that language, and so is the base of
            // a regional one (the libraries' `pt` behind our `pt-rBR`).
            val ownBases = own.map { if (it.startsWith("b+zh+")) "zh" else it.substringBefore('-') }.toSet()
            val extra = built.filterNot { it in own || it.substringBefore('-') in ownBases }
            val missing = own - "en" - built
            check(extra.isEmpty() && missing.isEmpty()) {
                "Languages of ${apk.name}: extra ${extra.sorted()}, missing ${missing.sorted()}. " +
                    "Keep androidResources.localeFilters in step with src/main/res/values-*."
            }
        }
    }
}

androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
        val languages = tasks.register<CheckApkLanguages>("checkApkLanguages") {
            apkDirectory.set(variant.artifacts.get(SingleArtifact.APK))
            stringFiles.from(fileTree("src/main/res") { include("values*/strings.xml") })
            aapt2.set(sdkComponents.aapt2.flatMap { it.executable })
        }
        tasks.named { it == "check" }.configureEach { dependsOn(languages) }
    }
}

// `test` alone only runs the screenshot tests; `check` also compares them with the goldens.
tasks.named("check") {
    dependsOn("verifyRoborazziDebug")
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

// The localization test reads the resource XML itself, which Gradle does not see as its input: without this a changed
// translation would leave the test up to date.
tasks.withType<Test>().configureEach {
    // The Robolectric sandboxes and the screenshots of one run no longer fit in Gradle's default of 512 MB.
    maxHeapSize = "1g"
    inputs.dir("src/main/res").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("resourceXml")
    // The same for the contract's list of tab icons (a copy in :vectors), which TabIconsTest reads.
    inputs.dir("../vectors/tabs").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("tabIcons")
}

dependencies {
    implementation(project(":hubkit"))
    implementation(project(":hubkit-android"))
    // In release too: the demo of the welcome screen runs the app on a fake hub in memory.
    implementation(project(":fakehub"))

    // Pushes: Cloud Messaging only, no Analytics and no other product of Firebase.
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)

    // The hubs' calls as calls of the phone: a headset, a watch or a car answers them.
    implementation(libs.androidx.core.telecom)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)
    // Custom Tabs: the browser-key step's device link opens in the browser, over the app (C4).
    implementation(libs.androidx.browser)
    // The QR scanner (O2): CameraX for the preview and frames, ZXing below for reading them.
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    // ZXing, pure Java: the decoder of the scanner and the encoder of one-time links' QR codes (F2, F4).
    implementation(libs.zxing.core)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.datastore.preferences)
    // The versions PLAN 6.1 fixed: without these the activity's and Compose's own dependencies pick older ones.
    // ProcessLifecycleOwner: the app's own foreground and background, not an activity's (T2.1).
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel)
    // `SavedStateHandle`: the tab and O1's steps across the death of the process.
    implementation(libs.androidx.lifecycle.viewmodel.savedstate)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)

    testImplementation(libs.junit)
    // A hub over TLS on MockWebServer, for the connector over the real HubClient.
    testImplementation(testFixtures(project(":hubkit")))
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    // Google's Accessibility Test Framework over a Compose tree on Robolectric (AccessibilityTest).
    testImplementation(libs.roborazzi.accessibility.check)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    // The empty activity the Compose test rule starts; debug only, as the tests that use it.
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    // The UI scenarios on a device (`fh:ios/FamilyHubUITests`): the app itself on a fake hub.
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.junit)
}
