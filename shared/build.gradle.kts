plugins {
    kotlin("multiplatform")
    id("com.android.library")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}
val skinTokensSource = providers.gradleProperty("skinTokensSource").orNull
val skinTokensJsonDir = providers.gradleProperty("skinTokensJsonDir").orNull
kotlin {
    jvmToolchain(21)
    androidTarget()
    jvm("desktop")
    sourceSets {
        commonMain.dependencies {
            api(compose.runtime)
            api(compose.foundation)
            implementation(compose.material3)
            // Conveyance design system. 0.5.1 is built on Kotlin 2.1.20 / Compose 1.8.2, matching this build.
            implementation("com.github.HereLiesAz.convey:convey:c91ef3e")
            api(compose.ui)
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
android {
    namespace = "com.hereliesaz.extrusionextraction.shared"
    compileSdk = 35
    defaultConfig {
        minSdk = 28
        if (skinTokensSource != null) {
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
            externalNativeBuild {
                cmake {
                    arguments += listOf("-DSKINTOKENS_SOURCE_DIR=$skinTokensSource", "-DANDROID_STL=c++_shared")
                    if (skinTokensJsonDir != null) arguments += "-Dnlohmann_json_DIR=$skinTokensJsonDir"
                    targets += listOf("ee_skintokens", "skintokens")
                }
            }
        }
    }
    if (skinTokensSource != null) {
        ndkVersion = "28.2.13676358"
        externalNativeBuild { cmake { path = rootProject.file("native/skintokens/CMakeLists.txt"); version = "3.31.6" } }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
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
