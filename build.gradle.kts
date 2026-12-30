plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.compose) apply false
    alias(libs.plugins.android.application) apply false
}

subprojects {
    // The suites take seconds; a test that hangs should not take the build with it.
    // Android Studio's Java works with files in a way of its own. The installed program has an ordinary one, and so do the tests.
    tasks.withType<Test>().configureEach { jvmArgs("-Djbr.java.io.use.nio=false") }
    tasks.withType<Test>().configureEach { timeout = java.time.Duration.ofMinutes(if (System.getenv("CI") != null) 10 else 2) }
}
