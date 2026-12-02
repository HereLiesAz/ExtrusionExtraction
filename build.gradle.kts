// Build-tool transitive dependencies (pulled in by the Android Gradle Plugin) with published
// advisories. Constraints raise them to the first fixed releases without changing plugin versions.
buildscript {
    dependencies {
        constraints {
            val fixed = mapOf(
                "com.google.guava:guava" to "33.7.2-jre",
                "com.google.protobuf:protobuf-java" to "3.25.5",
                "io.netty:netty-codec" to "4.1.137.Final",
                "io.netty:netty-codec-http" to "4.1.137.Final",
                "io.netty:netty-codec-http2" to "4.1.137.Final",
                "io.netty:netty-common" to "4.1.137.Final",
                "io.netty:netty-handler" to "4.1.137.Final",
                "io.netty:netty-handler-proxy" to "4.1.137.Final",
                "org.apache.commons:commons-compress" to "1.26.0",
                "org.apache.commons:commons-lang3" to "3.18.0",
                "org.bitbucket.b_c:jose4j" to "0.9.6",
                "org.bouncycastle:bcprov-jdk18on" to "1.85",
                "org.bouncycastle:bcpkix-jdk18on" to "1.85",
                "org.jdom:jdom2" to "2.0.6.1",
            )
            fixed.forEach { (module, version) -> classpath("$module:$version") { because("security advisories fixed in $version") } }
        }
    }
}

plugins {
    id("com.android.application") version "9.5.3" apply false
    // AGP 9 replaces com.android.library + androidTarget() with this single-variant KMP library plugin,
    // and builds Kotlin into the application plugin, so kotlin("android") is gone.
    id("com.android.kotlin.multiplatform.library") version "9.5.3" apply false
    kotlin("multiplatform") version "2.4.21" apply false
    kotlin("jvm") version "2.4.21" apply false
    id("org.jetbrains.compose") version "1.12.2" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
