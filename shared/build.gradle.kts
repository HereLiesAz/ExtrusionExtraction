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
            implementation("com.github.HereLiesAz.convey:convey:a6b27984d77801c834bf14650235b848c7c6eff7")
            api(compose.ui)
            // BackHandler lives in its own artifact; tied to the Compose plugin's own version so the two cannot drift.
            implementation("org.jetbrains.compose.ui:ui-backhandler:${org.jetbrains.compose.ComposeBuildConfig.composeVersion}")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        val androidMain by getting {
            kotlin.srcDir("src/jvmShared/kotlin")
            dependencies { implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0") }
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
            dependencies { implementation("com.microsoft.onnxruntime:onnxruntime:1.22.0") }
        }
    }
}
/** Native validation is opt-in via the same staging property used by packaging.
 * The Linux packaging lane already calls desktopTest with this property.
 */
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    val nativeStage = providers.gradleProperty("skinTokensNativeDir").orNull
    if (name == "desktopTest" && nativeStage != null) {
        systemProperty("ee.skintokens.smoke.native", file(nativeStage).resolve("common").absolutePath)
        systemProperty("ee.skintokens.smoke.reports", layout.buildDirectory.dir("reports/skintokens").get().asFile.absolutePath)
        outputs.upToDateWhen { false }
        testLogging.showStandardStreams = true
    }
}
