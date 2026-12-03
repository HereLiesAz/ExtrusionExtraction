package com.hereliesaz.extrusionextraction

import java.io.File
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.w3c.dom.NodeList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * JVM unit tests over the checked-in `AndroidManifest.xml` and `version.properties`; no device or merged manifest is needed.
 * They pin the app's attack surface (one launcher activity, one private foreground service, a short permission list, no
 * backup) so adding a component or permission is a deliberate edit to both the manifest and this test.
 * Run: `./gradlew :androidApp:testDebugUnitTest`. The Gradle build passes the file locations as system properties.
 */
class ManifestSanityTest {
    private val android = "http://schemas.android.com/apk/res/android"

    private val manifest: Element by lazy {
        val path = assertNotNull(System.getProperty("ee.manifest"), "ee.manifest is set by androidApp/build.gradle.kts")
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        factory.newDocumentBuilder().parse(File(path)).documentElement
    }

    private fun NodeList.elements(): List<Element> = (0 until length).map(::item).filterIsInstance<Element>()
    private fun Element.children(tag: String): List<Element> = childNodes.elements().filter { it.tagName == tag }
    private fun Element.attr(name: String): String? = getAttributeNS(android, name).takeIf { it.isNotEmpty() }
    private val application: Element get() = manifest.children("application").single()

    @Test
    fun onlyTheDeclaredPermissionsAreRequested() {
        val permissions = manifest.children("uses-permission").map { assertNotNull(it.attr("name")) }.sorted()
        // Network for model download and Colab; the data-sync foreground service (with its notification) keeps a
        // reconstruction alive while the app is backgrounded; the network-state check defers big downloads on metered links.
        val expected = listOf("INTERNET", "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_DATA_SYNC", "POST_NOTIFICATIONS", "ACCESS_NETWORK_STATE")
            .map { "android.permission.$it" }.sorted()
        assertEquals(expected, permissions)
        assertTrue(manifest.children("uses-permission-sdk-23").isEmpty())
    }

    @Test
    fun exactlyOneExportedActivityAndOnePrivateGenerationService() {
        val activities = application.children("activity")
        assertEquals(1, activities.size, "the app declares exactly one activity")
        val exported = activities.filter { it.attr("exported") == "true" }
        assertEquals(listOf(".MainActivity"), exported.map { it.attr("name") })
        for (component in listOf("receiver", "provider", "activity-alias")) {
            assertTrue(application.children(component).isEmpty(), "unexpected <$component> in the manifest")
        }
        val services = application.children("service")
        assertEquals(listOf(".GenerationService"), services.map { it.attr("name") }, "the only service is the generation keep-alive")
        assertEquals("false", services.single().attr("exported"), "the service is private")
        assertEquals("dataSync", services.single().attr("foregroundServiceType"))
        assertTrue(services.single().children("intent-filter").isEmpty(), "no way to start it from another app")
        // The one exported activity is the launcher entry point and nothing more: MAIN/LAUNCHER, no data/VIEW filters.
        val filters = exported.single().children("intent-filter")
        assertEquals(1, filters.size)
        val actions = filters.single().children("action").map { it.attr("name") }
        val categories = filters.single().children("category").map { it.attr("name") }
        assertEquals(listOf("android.intent.action.MAIN"), actions)
        assertEquals(listOf("android.intent.category.LAUNCHER"), categories)
        assertTrue(filters.single().children("data").isEmpty())
    }

    @Test
    fun applicationDoesNotAllowBackupOrCleartextOrDebugging() {
        assertEquals("false", application.attr("allowBackup"))
        assertTrue(application.attr("usesCleartextTraffic") != "true")
        assertTrue(application.attr("debuggable") != "true")
    }

    @Test
    fun versionPropertiesParsesAndHasANonNegativeFourPartVersion() {
        val path = assertNotNull(System.getProperty("ee.versionProperties"))
        val props = Properties().apply { File(path).inputStream().use { load(it) } }
        val parts = listOf("Major", "Minor", "Patch", "Build").map { props.getProperty("version$it")?.toIntOrNull() }
        assertTrue(parts.all { it != null && it >= 0 }, "version.properties needs integer versionMajor/Minor/Patch/Build: $parts")
    }
}
