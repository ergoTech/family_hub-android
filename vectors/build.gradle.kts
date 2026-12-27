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
    testImplementation(testFixtures(project(":hubkit")))
    testImplementation(libs.junit)
    // AppAuthenticator's ceremonies suspend on the prompt.
    testImplementation(libs.kotlinx.coroutines.core)
}

tasks.test {
    // The tests read the vector copies themselves, which Gradle does not see as their input: without this a changed
    // copy would leave the tests up to date. They run with this project's directory as the working directory.
    inputs.files(fileTree("sealed"), fileTree("confirm"), fileTree("tabs"), "README.md").withPropertyName("vectors")
        .withPathSensitivity(PathSensitivity.RELATIVE)

    // -PkotlinVectorOut=<file> (relative to the repository's root) makes a writeTheKotlinVector test write a fresh
    // kotlin-vector.json there: SealedVectorTest's or ConfirmKotlinVectorTest's, so pick one with --tests. Such a run
    // writes a file outside the task's outputs, so it is never up to date and never taken from the build cache.
    val kotlinVectorOut = providers.gradleProperty("kotlinVectorOut").map { rootDir.resolve(it).absolutePath }
    inputs.property("kotlinVectorOut", kotlinVectorOut.orElse(""))
    kotlinVectorOut.orNull?.let { systemProperty("fh.kotlinVectorOut", it) }
    outputs.upToDateWhen { !kotlinVectorOut.isPresent }
    outputs.doNotCacheIf("it writes kotlin-vector.json") { kotlinVectorOut.isPresent }

    // The top-level copies (app-authenticator.json) and SOURCES.md: the tests read them, so a change reruns them.
    inputs.files(fileTree(projectDir) { include("SOURCES.md", "*.json") })
        .withPathSensitivity(PathSensitivity.RELATIVE)
        .withPropertyName("topLevelVectors")
    inputs.files(fileTree("attest")).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("attestVectors")
    inputs.files(fileTree("push")).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("pushVectors")
    systemProperty("familyhub.vectors.dir", projectDir.absolutePath)
    // Where the tests write this app's own vectors (app-authenticator.json and app-connect-attestation.json for the
    // gatekeeper, push-vector.json and confirm-trust-vector.json for the hub's). An output, so a test result from the build cache brings the files
    // back with it.
    val out = layout.buildDirectory.dir("vectors-out")
    outputs.dir(out).withPropertyName("vectorsOut")
    systemProperty("familyhub.vectors.out", out.get().asFile.absolutePath)
}
