import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJLinkTask
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose)
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// The calculator: one page with everything in it.
sourceSets.main { resources.srcDir("../calculator/page") }

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(libs.pdfbox)
    implementation(libs.onnxruntime)
    testImplementation(kotlin("test-junit5"))
}

// The build without debugging: it runs two to three times faster on the tablet.
val apk = rootProject.file("tablet/build/outputs/apk/release/tablet-release.apk").absolutePath

// Reads handwritten problems. Too large for the program itself; models/math/README.md says where it is from.
val models = rootProject.file("models").absolutePath

val appVersion = providers.gradleProperty("sabbora.version").get()

// An installer has the tablet app and adb in it. Only then: running from the sources does not wait for them.
val packing = gradle.startParameter.taskNames.any { name -> listOf("package", "Distributable", "packedFiles").any { it in name } }

/** What the installer brings besides the program: the tablet app, and adb for laptops without it. */
val packedFiles = tasks.register<Sync>("packedFiles") {
    val sdk = providers.environmentVariable("ANDROID_HOME").orElse(
        providers.fileContents(rootProject.layout.projectDirectory.file("local.properties")).asText
            .map { text -> Properties().apply { load(text.reader()) }.getProperty("sdk.dir") },
    )
    into(layout.buildDirectory.dir("packed"))
    into("windows") {
        from(rootProject.file("tablet/build/outputs/apk/release/tablet-release.apk")) { rename { "Sabbora.apk" } }
        from(rootProject.file("LICENSE"), rootProject.file("THIRD-PARTY.md"))
    }
    into("windows/adb") { from(sdk.map { "$it/platform-tools" }) { include("adb.exe", "AdbWinApi.dll", "AdbWinUsbApi.dll", "NOTICE.txt") } }
    if (packing) dependsOn(":tablet:assembleRelease")
}

compose.desktop {
    application {
        mainClass = "com.sabbora.desktop.MainKt"
        jvmArgs += "-Dsabbora.version=$appVersion"
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "Sabbora"
            packageVersion = appVersion
            description = "Sabbora"
            vendor = "Sabbora"
            includeAllModules = true
            if (packing) appResourcesRootDir = layout.buildDirectory.dir("packed")
            windows {
                iconFile = file("icon/sabbora.ico")
                menu = true
                shortcut = true
                // No administrator is needed, for the first time or for an update.
                perUserInstall = true
                // In AppData\Local, beside the program's own data in Sabbora, which an update must not touch.
                installationPath = "SabboraApp" // Windows Installer refuses a folder in a folder here
                // Windows knows by this that a newer version replaces this one. It never changes.
                upgradeUuid = "8f1a5f0e-6f0b-4c1d-9d53-5b0c6a2f7e41"
            }
        }
    }
}

tasks.matching { it.name == "prepareAppResources" }.configureEach { if (packing) dependsOn(packedFiles) }

// The reader of problems is a program of its own (MathHelper), and the runtime comes without the one that starts it.
tasks.withType<AbstractJLinkTask>().configureEach {
    doLast { File(javaHome.get(), "bin/java.exe").copyTo(destinationDir.file("bin/java.exe").get().asFile, overwrite = true) }
}

// From the sources, both come from the project's own folders.
afterEvaluate { tasks.named<JavaExec>("run") { jvmArgs("-Dsabbora.apk=$apk", "-Dsabbora.models=$models") } }

/** Writes into the running laptop app as a tablet would: gradlew :desktop:simulateTablet */
tasks.register<JavaExec>("simulateTablet") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.sabbora.desktop.SimTabletKt"
}

/** Runs a touch recording through the ink code: gradlew :desktop:replayTouches --args="touches.csv out-folder" */
tasks.register<JavaExec>("replayTouches") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.sabbora.desktop.ReplayKt"
}

/** Reads handwritten problems from a file: gradlew :desktop:readProblems --args="problems.json" */
tasks.register<JavaExec>("readProblems") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.sabbora.desktop.ReadProblemsKt"
    jvmArgs("-Dsabbora.models=$models")
}

tasks.test {
    useJUnitPlatform()
    maxParallelForks = 2
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
