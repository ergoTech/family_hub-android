import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "familyhub.hubkit.android"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        minSdk = 30
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // PushSealOnDeviceTest opens the hub's push vector, and HpkeOnDeviceTest the confirmation vector, with the
    // device's own providers.
    sourceSets.named("androidTest") { assets.directories.addAll(listOf("../vectors/push", "../vectors/confirm")) }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

dependencies {
    api(project(":hubkit"))
    // The saved hubs (`DataStoreSavedHubs`); the app already keeps its appearance there.
    api(libs.androidx.datastore.preferences)
    // OwnerPrompt: AndroidX's BiometricPrompt survives a rotation, which the platform's own does not. Part of the API:
    // the prompt shows over a FragmentActivity.
    api(libs.androidx.biometric)
    // OwnerPrompt suspends on the system's prompt.
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)

    // Bundles sealed to a Keystore key, for KeystoreDeviceKeysTest.
    androidTestImplementation(testFixtures(project(":hubkit")))
    // On-device checks of platform behavior :hubkit relies on (java.net.IDN is ICU there, not the JDK's).
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.junit)
}
