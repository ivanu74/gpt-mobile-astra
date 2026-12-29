package dev.chungjungsoo.gptmobile.presentation.ui.setting

import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AstraProjectTest {
    @Test
    fun aboutLinksPointToTheForkAndItsInstallationAndLicenseFiles() {
        val root = "/ivanu74/gpt-mobile-astra"
        val destinations = listOf(AstraProject.REPOSITORY, AstraProject.INSTALL, AstraProject.LICENSE).map(::URI)
        for (uri in destinations) {
            assertEquals("https", uri.scheme)
            assertEquals("github.com", uri.rawAuthority)
            assertNull(uri.query)
        }
        assertEquals(listOf(root, "$root/blob/main/README.md", "$root/blob/main/LICENSE"), destinations.map { it.path })
        assertEquals("install-and-update", destinations[1].fragment)
    }
}
