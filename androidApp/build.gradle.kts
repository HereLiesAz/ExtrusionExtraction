import java.util.Properties
import javax.inject.Inject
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
// versionName is Major.Minor.Patch.Build, with Build taken from the same release number as the version code (or the
// checked-in baseline for local builds, so an ordinary local build stays deterministic). The tag vMAJOR.MINOR.PATCH.BUILD
// uses the same BUILD component.
val buildComponent = releaseCode ?: parts[3]
val skinTokensSource = providers.gradleProperty("skinTokensSource").orNull
val skinTokensJsonDir = providers.gradleProperty("skinTokensJsonDir").orNull
// LICENSE, THIRD_PARTY_NOTICES.md and licenses/ (incl. the Azrienoch OFL text and ONNX Runtime's notices) are packaged as
// APK assets (assets/THIRD_PARTY_NOTICES.md, assets/licenses/...), because the convey font and ONNX Runtime are bundled.
extra["noticesIncludeOrt"] = true
apply(from = rootProject.file("gradle/notices.gradle.kts"))
val stageNotices = extra["stageNotices"] as TaskProvider<Sync>
// AGP 9 only accepts a generated asset directory through the variant API, which needs a task with a DirectoryProperty output.
abstract class CopyNoticesToAssets @Inject constructor(private val files: FileSystemOperations) : DefaultTask() {
    @get:InputFiles abstract val notices: ConfigurableFileCollection
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @TaskAction fun copy() { files.sync { from(notices); into(outputDir) } }
}
val noticesAssets = tasks.register<CopyNoticesToAssets>("copyNoticesToAssets") {
    notices.from(stageNotices)
    outputDir.set(layout.buildDirectory.dir("generated/noticesAssets"))
}
android {
    namespace = "com.hereliesaz.extrusionextraction"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.hereliesaz.extrusionextraction"
        minSdk = 28
        targetSdk = 35
        versionCode = releaseCode ?: (parts[3] + 1)
        versionName = (parts.take(3) + buildComponent).joinToString(".")
        buildConfigField("boolean", "PUBLISHED_GITHUB_BUILD", (releaseCode != null).toString())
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
    buildFeatures { compose = true; buildConfig = true }
    // AGP 9 refuses to run lint on a JVM older than the project's target; pin lint to 21 so a Gradle
    // daemon on 17 (CodeQL's autobuild) still resolves the task graph.
    lint { toolchain { languageVersion.set(JavaLanguageVersion.of(21)) } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}
kotlin { jvmToolchain(21) }
androidComponents {
    onVariants { variant -> variant.sources.assets?.addGeneratedSourceDirectory(noticesAssets, CopyNoticesToAssets::outputDir) }
}
dependencies {
    implementation("com.github.HereLiesAz.AzNavRail:aznavrail-updates-compat:7052fedf07d3235b74c4848ab5284031393c6d5b")
    implementation(project(":shared"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.browser)
    implementation(libs.play.services.auth)
    implementation(libs.kotlinx.coroutines.android)
    // JVM unit tests (src/test): manifest/version sanity checks that need no device. UI/platform tests may add to this.
    // AGP 9 builds Kotlin in and does not infer a kotlin-test framework variant, so name the JUnit 4 binding explicitly.
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.junit)
}
tasks.withType<Test>().configureEach {
    // Unit tests read the checked-in manifest and version file directly; hand them absolute paths.
    val manifestFile = layout.projectDirectory.file("src/main/AndroidManifest.xml")
    val versionFile = rootProject.layout.projectDirectory.file("version.properties")
    // Declared as inputs so editing either file re-runs (and is never cached over) the tests that read it.
    inputs.file(manifestFile).withPropertyName("manifest").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(versionFile).withPropertyName("versionProperties").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("ee.manifest", manifestFile.asFile.absolutePath)
    systemProperty("ee.versionProperties", versionFile.asFile.absolutePath)
}
