import org.jetbrains.kotlin.gradle.targets.js.yarn.YarnLockMismatchReport
import org.jetbrains.kotlin.gradle.targets.js.yarn.YarnRootEnvSpec

plugins { alias(libs.plugins.kotlin.multiplatform) }
kotlin {
    js(IR) {
        browser {
            commonWebpackConfig { outputFileName = "webApp.js" }
        }
        binaries.executable()
    }
    sourceSets {
        val jsMain by getting {
            kotlin.srcDir("../shared/src/commonMain/kotlin")
            // App.kt, Workspace.kt and everything under ui/ is Compose; the browser workspace is DOM-only.
            kotlin.exclude("**/App.kt","**/Workspace.kt","**/ui/**")
            dependencies {
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.kotlin.dom.api.compat)
            }
        }
        val jsTest by getting {
            dependencies { implementation(kotlin("test")) }
        }
    }
}

// The distribution redistributes Kotlin/JS, kotlinx.coroutines and kotlinx.serialization (Apache-2.0): ship LICENSE,
// THIRD_PARTY_NOTICES.md and licenses/ at the site root, beside index.html.
apply(from = rootProject.file("../gradle/notices.gradle.kts"))
val stageNotices = extra["stageNotices"] as TaskProvider<Sync>
tasks.named<Copy>("jsProcessResources") { from(stageNotices) }

// kotlin-js-store/yarn.lock pins every npm package (with integrity hashes); a build whose npm graph differs from it fails
// instead of silently rewriting it. After changing JS dependencies or the Kotlin version, regenerate and review the lock with
//   ./gradlew -p webApp kotlinUpgradeYarnLock
// (Node.js and Yarn themselves are downloaded by the Kotlin plugin from nodejs.org / github.com/yarnpkg without checksums.)
rootProject.extensions.configure<YarnRootEnvSpec> {
    yarnLockMismatchReport.set(YarnLockMismatchReport.FAIL)
    yarnLockAutoReplace.set(false)
    reportNewYarnLock.set(true)
}
