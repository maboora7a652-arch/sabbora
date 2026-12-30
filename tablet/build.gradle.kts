plugins {
    alias(libs.plugins.android.application)
}

val appVersion = providers.gradleProperty("sabbora.version").get()

android {
    namespace = "com.sabbora.tablet"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.sabbora.tablet"
        minSdk = 23
        targetSdk = 36
        // 1.2.3 is 10203, as in versionCode() of the laptop app, which compares the two.
        versionCode = appVersion.split('.').fold(0) { code, part -> code * 100 + part.toInt() }
        versionName = appVersion
        // The handwriting reader is native code. Real tablets need only these two.
        ndk.abiFilters += listOf("arm64-v8a", "armeabi-v7a")
    }

    buildTypes {
        // What people run. Android runs a debug build two to three times slower. Signed with the same
        // key as the debug build, so that either can be installed over the other and nothing is lost.
        release {
            signingConfig = signingConfigs["debug"]
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions.unitTests {
        isIncludeAndroidResources = true
        // The two test classes run side by side.
        all {
            it.maxParallelForks = 2
            it.testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
        }
    }

    // The calculator: one page with everything in it.
    sourceSets["main"].assets.directories.add("../calculator/page")

    // Recordings of real touches. They are not published, and the tests that need them are skipped without them.
    sourceSets["test"].resources.directories.add("../desktop/src/test/resources")
}

dependencies {
    implementation(project(":core"))
    implementation(libs.digital.ink)
    testImplementation(libs.robolectric)
    testImplementation(libs.junit4)
}
