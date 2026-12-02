// Separate build (its own settings): shares the root version catalog and the optional Maven mirror
// (-PmavenMirror=<url> or EE_MAVEN_MIRROR, tried before Maven Central; see the root settings.gradle.kts).
pluginManagement {
    repositories {
        providers.gradleProperty("mavenMirror").orElse(providers.environmentVariable("EE_MAVEN_MIRROR")).orNull
            ?.takeIf { it.isNotBlank() }?.let { maven(it) }
        gradlePluginPortal(); mavenCentral()
    }
}
dependencyResolutionManagement {
    versionCatalogs { create("libs") { from(files("../gradle/libs.versions.toml")) } }
    // Kotlin/JS registers the Node.js and Yarn download repositories on the project itself, which
    // FAIL_ON_PROJECT_REPOS rejects ("repository ... was added by unknown code"). PREFER_SETTINGS ignores
    // project repositories, so the same two distributions are declared here instead, with the same layouts.
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        providers.gradleProperty("mavenMirror").orElse(providers.environmentVariable("EE_MAVEN_MIRROR")).orNull
            ?.takeIf { it.isNotBlank() }?.let { maven(it) }
        mavenCentral()
        exclusiveContent {
            forRepository {
                ivy("https://nodejs.org/dist") {
                    name = "Node Distributions at https://nodejs.org/dist"
                    patternLayout { artifact("v[revision]/[artifact](-v[revision]-[classifier]).[ext]") }
                    metadataSources { artifact() }
                }
            }
            filter { includeModule("org.nodejs", "node") }
        }
        exclusiveContent {
            forRepository {
                ivy("https://github.com/yarnpkg/yarn/releases/download") {
                    name = "Yarn Distributions at https://github.com/yarnpkg/yarn/releases/download"
                    patternLayout { artifact("v[revision]/[artifact](-v[revision]).[ext]") }
                    metadataSources { artifact() }
                }
            }
            filter { includeModule("com.yarnpkg", "yarn") }
        }
    }
}
rootProject.name = "ExtrusionExtraction-web"
