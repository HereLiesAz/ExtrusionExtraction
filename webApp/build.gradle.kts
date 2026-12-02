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
            // App.kt and everything under ui/ is Compose; the browser workspace is DOM-only.
            kotlin.exclude("**/App.kt","**/ui/**")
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
