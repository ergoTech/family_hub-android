import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    // Test helpers shared with other modules: a hub over real TLS on MockWebServer (the client's tests here and the
    // app's) and sealed values opened as the module opens them (:vectors).
    `java-test-fixtures`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
        // Hide JDK APIs newer than 17 when the build runs on a newer JDK.
        freeCompilerArgs.add("-Xjdk-release=17")
    }
}

dependencies {
    // Reads and writes every JSON body: discovery and the hub's answers. Part of the API: `HubError.details` is a
    // `JsonObject`.
    api(libs.kotlinx.serialization.json)
    // The HTTP client: `HubClient` takes a base `OkHttpClient`, so it is part of the API.
    api(libs.okhttp)
    // Suspends on OkHttp's calls and cancels them with the coroutine.
    implementation(libs.kotlinx.coroutines.core)
    // HPKE, for sealing envelopes only (`ConfirmHpke.kt`). The Android artifact is a plain jar that runs on the JVM
    // too, and unlike `tink` it carries its own shaded protobuf.
    implementation(libs.tink.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.core)

    testFixturesApi(libs.kotlinx.coroutines.core)
    testFixturesApi(libs.okhttp)
    testFixturesApi(libs.okhttp.mockwebserver)
}
