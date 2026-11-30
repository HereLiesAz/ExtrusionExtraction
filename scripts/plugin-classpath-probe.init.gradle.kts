// Regression probe for the advisory constraints in the root build.gradle.kts.
// Prints which jar the Android Gradle Plugin's own class loader serves each class from:
//   ANDROID_HOME=/path/to/sdk ./gradlew help -q -I scripts/plugin-classpath-probe.init.gradle.kts | grep AGP-CLASSLOADER
// Expect netty 4.1.137, bcprov 1.85, guava 33.7.2, protobuf 3.25.5, commons-compress 1.26.0, jdom2 2.0.6.1, commons-lang3 3.18.0.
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
