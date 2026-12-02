pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google(); mavenCentral()
        // convey (Conveyance design system) is published through JitPack only.
        maven("https://jitpack.io") { content { includeGroup("com.github.HereLiesAz.convey"); includeGroup("com.github.HereLiesAz") } }
    }
}
rootProject.name = "ExtrusionExtraction"
include(":shared", ":androidApp", ":desktopApp")
