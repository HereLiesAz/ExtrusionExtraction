plugins {
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}
kotlin {
    jvmToolchain(21)
    // AGP 9's single-variant KMP library target. It has no NDK/CMake support: the optional native SkinTokens
    // build (-PskinTokensSource) lives in :androidApp, which packages the .so files into the APK.
    androidLibrary {
        namespace = "com.hereliesaz.extrusionextraction.shared"
        compileSdk = 37
        minSdk = 28
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21) }
    }
    jvm("desktop")
    sourceSets {
        commonMain.dependencies {
            api(compose.runtime)
            api(compose.foundation)
            implementation(compose.material3)
            // Conveyance design system: convey main (Kotlin 2.4 / Compose 1.12), including the chip and switch colour parameters.
            implementation(libs.convey)
            api(compose.ui)
            // BackHandler lives in its own artifact; tied to the Compose plugin's own version so the two cannot drift.
            implementation("org.jetbrains.compose.ui:ui-backhandler:${org.jetbrains.compose.ComposeBuildConfig.composeVersion}")
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        val androidMain by getting {
            kotlin.srcDir("src/jvmShared/kotlin")
            dependencies { implementation(libs.onnxruntime.android) }
        }
        val desktopTest by getting {
            dependencies {
                @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
                implementation(compose.uiTest)
                implementation(compose.desktop.currentOs)
            }
        }
        val desktopMain by getting {
            kotlin.srcDir("src/jvmShared/kotlin")
            dependencies { implementation(libs.onnxruntime) }
        }
    }
}
/** Native validation is opt-in via the same staging property used by packaging.
 * The Linux packaging lane already calls desktopTest with this property.
 */
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    val nativeStage = providers.gradleProperty("skinTokensNativeDir").orNull
    // TouchScreenshots.render is gated on this environment variable, which Gradle would otherwise not consider an input.
    if (name == "desktopTest" && System.getenv("EE_SCREENS") != null) {
        outputs.upToDateWhen { false }
        outputs.cacheIf { false }
    }
    if (name == "desktopTest" && nativeStage != null) {
        systemProperty("ee.skintokens.smoke.native", file(nativeStage).resolve("common").absolutePath)
        systemProperty("ee.skintokens.smoke.reports", layout.buildDirectory.dir("reports/skintokens").get().asFile.absolutePath)
        // The model-backed test downloads ~1.25 GB over the network and loads staged native libraries: it must really run every
        // time. upToDateWhen{false} alone does not stop a FROM-CACHE restore under org.gradle.caching=true, so the task is also
        // made uncacheable, and the staged native directory (otherwise only a path string) is declared as an input so a
        // rebuilt native library is never mistaken for an unchanged one by anything that does reuse results.
        outputs.upToDateWhen { false }
        outputs.cacheIf { false }
        inputs.dir(file(nativeStage)).withPropertyName("skinTokensNativeDir").withPathSensitivity(PathSensitivity.NONE)
        testLogging.showStandardStreams = true
    }
}
