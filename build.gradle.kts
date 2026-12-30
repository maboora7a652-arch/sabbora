plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.compose) apply false
    alias(libs.plugins.android.application) apply false
}

subprojects {
    // The suites take seconds; a test that hangs should not take the build with it.
    tasks.withType<Test>().configureEach { timeout = java.time.Duration.ofMinutes(if (System.getenv("CI") != null) 10 else 2) }
}
