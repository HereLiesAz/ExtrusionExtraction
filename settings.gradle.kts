// Optional Maven Central mirror, tried BEFORE Maven Central / the plugin portal when set:
//   ./gradlew -PmavenMirror=https://mirror.example/maven2 ...   or   EE_MAVEN_MIRROR=https://mirror.example/maven2
// Unset (the default) leaves the repository order unchanged. It exists because a cold-cache build against
// Maven Central alone can fail with HTTP 429 (see docs/ARCHITECTURE.md, "Cold-cache HTTP 429").
// pluginManagement is evaluated in isolation, so the lookup is repeated in both blocks below.
pluginManagement {
    repositories {
        providers.gradleProperty("mavenMirror").orElse(providers.environmentVariable("EE_MAVEN_MIRROR")).orNull
            ?.takeIf { it.isNotBlank() }?.let { maven(it) }
        google(); mavenCentral(); gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // Only the standalone updater resolves from this published Maven repository.
        exclusiveContent {
            forRepository { maven("https://raw.githubusercontent.com/HereLiesAz/AzNavRail/update-maven/") }
            filter { includeModule("com.github.HereLiesAz.AzNavRail", "aznavrail-updates-compat") }
        }
        providers.gradleProperty("mavenMirror").orElse(providers.environmentVariable("EE_MAVEN_MIRROR")).orNull
            ?.takeIf { it.isNotBlank() }?.let { maven(it) }
        google(); mavenCentral()
        // convey (Conveyance design system) is published through JitPack only: the exact module group, nothing wider,
        // and exclusive, so that group is never requested from Maven Central/Google and JitPack serves nothing else.
        // The pinned commit lives in gradle/libs.versions.toml.
        exclusiveContent {
            forRepository { maven("https://jitpack.io") }
            filter { includeGroup("com.github.HereLiesAz.convey") }
        }
    }
}
rootProject.name = "ExtrusionExtraction"
include(":shared", ":androidApp", ":desktopApp")
