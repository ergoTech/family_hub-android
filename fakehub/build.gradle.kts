import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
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
    api(project(":hubkit"))
    // The answers' latency (`delay`).
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
    // Device keys in software, for a phone's registration.
    testImplementation(testFixtures(project(":hubkit")))
}
