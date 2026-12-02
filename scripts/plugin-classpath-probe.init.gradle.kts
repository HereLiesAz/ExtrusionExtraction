// Regression probe for the advisory constraints in the root build.gradle.kts.
// Prints which jar the Android Gradle Plugin's own class loader serves each class from:
//   ANDROID_HOME=/path/to/sdk ./gradlew help -q -I scripts/plugin-classpath-probe.init.gradle.kts | grep AGP-CLASSLOADER
// On AGP 9.5.3 expect: netty "not loadable" (AGP no longer ships it; that constraint is dead), bcprov 1.85, guava 33.7.2-jre,
// protobuf 3.25.5, commons-compress 1.27.1 (above the 1.26.0 floor; that constraint is inert), jdom2 2.0.6.1, commons-lang3 3.18.0.
// Results and their meaning are recorded in docs/SECURITY_CONSTRAINTS.md; update it when you re-run this.
// Covers the root build only. headless/ and webApp/ are separate KGP-only builds that do not apply these constraints.
// Which jar does the loaded Android Gradle Plugin's own class loader serve each class from?
gradle.projectsEvaluated {
    val plugin = rootProject.project(":androidApp").plugins.findPlugin("com.android.application")
    val loader = plugin!!.javaClass.classLoader
    listOf("io.netty.handler.codec.http2.Http2FrameCodec", "org.bouncycastle.jce.provider.BouncyCastleProvider",
           "com.google.common.collect.ImmutableList", "com.google.protobuf.Message",
           "org.apache.commons.compress.archivers.zip.ZipFile", "org.jdom2.Document", "org.apache.commons.lang3.StringUtils").forEach { name ->
        val where = try { Class.forName(name, false, loader).protectionDomain.codeSource.location.path.substringAfterLast('/') } catch (e: Throwable) { "not loadable: ${e.javaClass.simpleName}" }
        println("AGP-CLASSLOADER $name -> $where")
    }
}
