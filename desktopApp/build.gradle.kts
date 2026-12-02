import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.util.Properties
plugins {
    kotlin("jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}
kotlin { jvmToolchain(21) }
dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(kotlin("test"))
}
val state = Properties().apply { rootProject.file("version.properties").inputStream().use { load(it) } }
// The product version remains canonical. macOS requires a positive installer major.
val productVersionParts = listOf("Major", "Minor", "Patch").map { state.getProperty("version" + it).toInt() }
val productVersion = productVersionParts.joinToString(".")
val macInstallerVersion = listOf(Math.addExact(productVersionParts[0], 1), productVersionParts[1], productVersionParts[2]).joinToString(".")
version = productVersion
// jpackage constrains the installer version (MSI: three numeric parts, major/minor <= 255, build <= 65535; DMG: positive
// major), so the installer keeps Major.Minor.Patch only and cannot carry the BUILD component. The full four-part version
// (Major.Minor.Patch.Build, BUILD = the central release number -PeeReleaseVersionCode, else the version.properties
// baseline, matching androidApp's versionName and the vMAJOR.MINOR.PATCH.BUILD tag) is recorded in two places the app can read:
// the jar manifest's Implementation-Version and `build-info.properties` in the application resources directory.
val buildComponent = providers.gradleProperty("eeReleaseVersionCode").orNull?.let {
    it.toIntOrNull()?.takeIf { code -> code in 1..2100000000 }
        ?: error("eeReleaseVersionCode must be a positive integer")
} ?: state.getProperty("versionBuild").toInt()
val fullVersion = "$productVersion.$buildComponent"
tasks.jar { manifest { attributes("Implementation-Title" to "ExtrusionExtraction", "Implementation-Version" to fullVersion) } }
// LICENSE, THIRD_PARTY_NOTICES.md and licenses/ (incl. the Azrienoch OFL text and ONNX Runtime's notices) ship in the
// application's resources directory of every installer, next to the optional native SkinTokens libraries.
extra["noticesIncludeOrt"] = true
apply(from = rootProject.file("gradle/notices.gradle.kts"))
val stageNotices = extra["stageNotices"] as TaskProvider<Sync>
val stageAppResources = tasks.register<Sync>("stageAppResources") {
    description = "Application resources root: notices in common/, plus the staged native libraries when -PskinTokensNativeDir is set."
    into(layout.buildDirectory.dir("appResources"))
    providers.gradleProperty("skinTokensNativeDir").orNull?.let { from(file(it)) }
    into("common") {
        from(stageNotices)
        // Constant per invocation: changing -PeeReleaseVersionCode re-stages this file.
        from(resources.text.fromString("version=$productVersion\nbuild=$buildComponent\nfullVersion=$fullVersion\n")) { rename { "build-info.properties" } }
    }
}
compose.desktop {
    application {
        mainClass = "com.hereliesaz.extrusionextraction.desktop.MainKt"
        nativeDistributions {
            appResourcesRootDir.set(layout.dir(stageAppResources.map { it.destinationDir }))
            licenseFile.set(rootProject.file("LICENSE"))
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "ExtrusionExtraction"
            packageVersion = productVersion
            macOS {
                packageVersion = macInstallerVersion
                iconFile.set(project.file("icons/icon.icns"))
            }
            windows {
                iconFile.set(project.file("icons/icon.ico"))
                // jpackage does not create a Start menu entry unless explicitly requested.
                menu = true
                menuGroup = "ExtrusionExtraction"
            }
            linux { iconFile.set(project.file("icons/icon.png")) }
            // jdk.crypto.ec: on JDK 21 the EC TLS cipher suites/key exchange are a separate module; without it jlink drops them and
            // HTTPS to hosts that only negotiate ECDHE (e.g. huggingface.co) fails. java.net.http / java.sql are not used.
            modules("java.desktop", "java.logging", "jdk.unsupported", "jdk.httpserver", "jdk.crypto.ec")
        }
    }
}
