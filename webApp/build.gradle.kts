plugins { kotlin("multiplatform") version "2.4.21" }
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
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
                implementation("org.jetbrains.kotlin:kotlin-dom-api-compat:2.4.21")
            }
        }
        val jsTest by getting {
            dependencies { implementation(kotlin("test")) }
        }
    }
}
