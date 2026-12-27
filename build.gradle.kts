// AGP 9 compiles Kotlin itself. Declaring the Kotlin plugin here puts the catalog's
// Kotlin version on the build classpath, so the Android modules use it too instead of
// the older one AGP ships with.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.google.services) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.roborazzi) apply false
}
