package app.getmirza.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The store build (Cafe Bazaar, Myket) must not update itself from outside the store and must not ask to install
 * packages. The test builds (beta) keep their self-update exactly as before.
 */
class StoreBuildTest {
    private val ns = "http://schemas.android.com/apk/res/android"
    private val tools = "http://schemas.android.com/tools"
    private val installPermission = "android.permission.REQUEST_INSTALL_PACKAGES"
    private val updateReceiver = "app.getmirza.qalam.UpdateReceiver"

    private fun manifest(path: String) = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(File(path))

    private fun names(path: String, tag: String) = manifest(path).getElementsByTagName(tag).let { list ->
        (0 until list.length).associate { i ->
            val e = list.item(i) as org.w3c.dom.Element
            e.getAttributeNS(ns, "name") to e.getAttributeNS(tools, "node")
        }
    }

    @Test
    fun `test builds keep the install permission and the update receiver`() {
        assertEquals("", names("src/main/AndroidManifest.xml", "uses-permission")[installPermission])
        assertEquals("", names("src/main/AndroidManifest.xml", "receiver")[updateReceiver])
    }

    @Test
    fun `the store build removes the install permission and the update receiver`() {
        assertEquals("remove", names("src/store/AndroidManifest.xml", "uses-permission")[installPermission])
        assertEquals("remove", names("src/store/AndroidManifest.xml", "receiver")[updateReceiver])
    }

    @Test
    fun `the Bazaar build removes the same and adds only its purchase screen`() {
        assertEquals("remove", names("src/bazaar/AndroidManifest.xml", "uses-permission")[installPermission])
        assertEquals("remove", names("src/bazaar/AndroidManifest.xml", "receiver")[updateReceiver])
        assertEquals(setOf(".billing.BazaarSubscriptionActivity"), names("src/bazaar/AndroidManifest.xml", "activity").keys)
        assertTrue(names("src/bazaar/AndroidManifest.xml", "uses-permission").filterValues { it != "remove" }.isEmpty())
    }

    // Poolakey hears a purchase only in the screen instance that opened Bazaar; a rotation must not replace it.
    @Test
    fun `the purchase screen survives rotation and theme changes`() {
        val screen = manifest("src/bazaar/AndroidManifest.xml").getElementsByTagName("activity").item(0) as org.w3c.dom.Element
        val changes = screen.getAttributeNS(ns, "configChanges").split('|').toSet()
        assertTrue(changes.toString(), changes.containsAll(setOf("orientation", "screenSize", "uiMode", "locale")))
    }

    @Test
    fun `the store overlay adds no permission of its own`() {
        val added = names("src/store/AndroidManifest.xml", "uses-permission").filterValues { it != "remove" }
        assertTrue("store overlay must only remove: $added", added.isEmpty())
    }

    // JVM tests only run for the debug build (the same as the test builds). The finished store APK is checked by
    // scripts/build-store-keyboard.sh: no install permission, no update receiver, IN_APP_UPDATE false, stable channel.
    @Test
    fun `in-app update stays on in the builds that are not the store build`() {
        assertEquals("debug", BuildConfig.BUILD_TYPE)
        assertTrue(BuildConfig.IN_APP_UPDATE)
    }

    // Owner, 2026-11-14: each store has its own build, so its payment never has to guess the store.
    // The site and test builds belong to no store.
    @Test
    fun `the builds that are not a store build belong to no store`() {
        assertEquals("", BuildConfig.STORE)
    }
}
