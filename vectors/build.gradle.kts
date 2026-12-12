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
    testImplementation(project(":hubkit"))
    testImplementation(libs.junit)
}

tasks.test {
    // The copied vectors and SOURCES.md: the tests read them, so a changed file reruns them.
    inputs.files(fileTree(projectDir) { include("SOURCES.md", "*.json") })
        .withPathSensitivity(PathSensitivity.RELATIVE)
        .withPropertyName("vectors")
    systemProperty("familyhub.vectors.dir", projectDir.absolutePath)
    // Where the tests write this app's own vectors (app-authenticator.json for the gatekeeper's test). An output, so
    // a test result from the build cache brings the file back with it.
    val out = layout.buildDirectory.dir("vectors-out")
    outputs.dir(out).withPropertyName("vectorsOut")
    systemProperty("familyhub.vectors.out", out.get().asFile.absolutePath)
}
