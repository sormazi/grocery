package app.grocerylist.local

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * Reads the debug merged manifest, which is what the Android unit tests build; the release manifest is merged from
 * the same source manifest and dependencies (including libraries' services). Fails if a location foreground service
 * appears, the target API changes from 36, or location permissions change.
 */
class LocationManifestTest {
    private fun mergedManifest(): File {
        val candidates = generateSequence(File("").absoluteFile) { it.parentFile }
            .flatMap { root ->
                listOf(
                    File(root, "build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml"),
                    File(root, "app/build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml")
                ).asSequence()
            }
        val file = candidates.firstOrNull(File::isFile)
        assertNotNull("run processDebugMainManifest before this test (merged AndroidManifest.xml not found)", file)
        return file!!
    }

    @Test fun staysOnTarget36AndNoForegroundServiceUsesLocation() {
        val namespace = "http://schemas.android.com/apk/res/android"
        val xml = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(mergedManifest())
        val usesSdk = xml.getElementsByTagName("uses-sdk").item(0) as Element
        assertEquals("target API must stay 36", "36", usesSdk.getAttributeNS(namespace, "targetSdkVersion"))

        val permissions = (0 until xml.getElementsByTagName("uses-permission").length)
            .map { (xml.getElementsByTagName("uses-permission").item(it) as Element).getAttributeNS(namespace, "name") }
            .toSet()
        assertFalse("a foreground location service permission appeared", "android.permission.FOREGROUND_SERVICE_LOCATION" in permissions)
        assertEquals(
            "location permissions must not be added or removed",
            setOf(
                "android.permission.ACCESS_COARSE_LOCATION",
                "android.permission.ACCESS_FINE_LOCATION",
                "android.permission.ACCESS_BACKGROUND_LOCATION"
            ),
            permissions.filter { "LOCATION" in it }.toSet()
        )

        val foregroundLocation = (0 until xml.getElementsByTagName("service").length)
            .map { xml.getElementsByTagName("service").item(it) as Element }
            .filter { service ->
                service.getAttributeNS(namespace, "foregroundServiceType")
                    .split('|').map(String::trim).any { it == "location" }
            }
            .map { it.getAttributeNS(namespace, "name") }
        assertTrue(
            "no foreground service may use location: $foregroundLocation",
            foregroundLocation.isEmpty()
        )
    }
}
