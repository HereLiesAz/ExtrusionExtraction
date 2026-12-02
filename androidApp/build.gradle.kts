import java.util.Properties
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
val state = Properties().apply { rootProject.file("version.properties").inputStream().use { load(it) } }
val parts = listOf("Major", "Minor", "Patch", "Build").map { state.getProperty("version" + it).toInt() }
// Central prereleases use the monotonically increasing desktop workflow run
// number as Android's upgrade code. Local builds retain the checked-in baseline.
val releaseCode = providers.gradleProperty("eeReleaseVersionCode").orNull?.let {
    it.toIntOrNull()?.takeIf { code -> code in 1..2100000000 }
        ?: error("eeReleaseVersionCode must be a positive Android version code")
}
val skinTokensSource = providers.gradleProperty("skinTokensSource").orNull
val skinTokensJsonDir = providers.gradleProperty("skinTokensJsonDir").orNull
android {
    namespace = "com.hereliesaz.extrusionextraction"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.hereliesaz.extrusionextraction"
        minSdk = 28
        targetSdk = 35
        versionCode = releaseCode ?: (parts[3] + 1)
        versionName = parts.joinToString(".")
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
    buildFeatures { compose = true }
    // AGP 9 refuses to run lint on a JVM older than the project's target; pin lint to 21 so a Gradle
    // daemon on 17 (CodeQL's autobuild) still resolves the task graph.
    lint { toolchain { languageVersion.set(JavaLanguageVersion.of(21)) } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}
kotlin { jvmToolchain(21) }
dependencies {
    implementation(project(":shared"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.browser:browser:1.8.0")
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}
