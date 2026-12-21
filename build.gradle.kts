// Top-level build file.
//
// AGP 9 has built-in Kotlin, so there is no `org.jetbrains.kotlin.android` plugin.
// Declaring the Compose compiler plugin here at 2.5.0 also puts Kotlin Gradle Plugin 2.5.0 on the
// build classpath, which is what built-in Kotlin then uses. 2.5.0 is the Kotlin version
// InnerTubeX v0.14.0 itself is built with.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
