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
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    versionCatalogs { create("libs") { from(files("../gradle/libs.versions.toml")) } }
    repositories {
        providers.gradleProperty("mavenMirror").orElse(providers.environmentVariable("EE_MAVEN_MIRROR")).orNull
            ?.takeIf { it.isNotBlank() }?.let { maven(it) }
        mavenCentral()
    }
}
rootProject.name = "ExtrusionExtraction-headless"
