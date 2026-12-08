package app.getmirza.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    private val myketPermission = "ir.mservices.market.BILLING"

    private fun manifest(path: String) = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(File(path))

    private fun names(path: String, tag: String) = manifest(path).getElementsByTagName(tag).let { list ->
        (0 until list.length).associate { i ->
            val e = list.item(i) as org.w3c.dom.Element
            e.getAttributeNS(ns, "name") to e.getAttributeNS(tools, "node")
        }
    }

    private fun removed(path: String): Set<String> = manifest(path).getElementsByTagName("*").let { list ->
        (0 until list.length).mapNotNull { i ->
            val e = list.item(i) as org.w3c.dom.Element
            e.takeIf { it.getAttributeNS(tools, "node") == "remove" }
                ?.let { "${it.tagName}:${it.getAttributeNS(ns, "name")}" }
        }.toSet()
    }

    @Test
    fun `test builds keep the install permission and the update receiver`() {
        assertEquals("", names("src/main/AndroidManifest.xml", "uses-permission")[installPermission])
        assertEquals("", names("src/main/AndroidManifest.xml", "receiver")[updateReceiver])
    }

    @Test
    fun `the Bazaar build removes the same and adds only its purchase screen`() {
        assertEquals("remove", names("src/bazaar/AndroidManifest.xml", "uses-permission")[installPermission])
        assertEquals("remove", names("src/bazaar/AndroidManifest.xml", "receiver")[updateReceiver])
        assertEquals(setOf(".billing.BazaarSubscriptionActivity"), names("src/bazaar/AndroidManifest.xml", "activity").keys)
        assertTrue(names("src/bazaar/AndroidManifest.xml", "uses-permission").filterValues { it != "remove" }.isEmpty())
    }

    @Test
    fun `the Myket build removes updater parts and adds only Myket billing and its purchase screen`() {
        val path = "src/myket/AndroidManifest.xml"
        assertEquals("remove", names(path, "uses-permission")[installPermission])
        assertEquals("remove", names(path, "receiver")[updateReceiver])
        assertEquals(setOf(".billing.MyketSubscriptionActivity"), names(path, "activity").keys)
        assertEquals(setOf(myketPermission), names(path, "uses-permission").filterValues { it != "remove" }.keys)
        assertEquals(setOf("ir.mservices.market"), names(path, "package").keys)
        assertEquals(
            setOf("uses-permission:$installPermission", "receiver:$updateReceiver"),
            removed(path),
        )
    }

    // Poolakey hears a purchase only in the screen instance that opened Bazaar; a rotation must not replace it.
    @Test
    fun `the purchase screen survives rotation and theme changes`() {
        val screen = manifest("src/bazaar/AndroidManifest.xml").getElementsByTagName("activity").item(0) as org.w3c.dom.Element
        val changes = screen.getAttributeNS(ns, "configChanges").split('|').toSet()
        assertTrue(changes.toString(), changes.containsAll(setOf("orientation", "screenSize", "uiMode", "locale")))
    }

    @Test
    fun `the Myket purchase screen sells the dictation plans only, no coin pack`() {
        // Myket's review (11 Dec) bought a coin pack that is not in the panel and failed; the shop verifies plans only.
        val source = File("src/myket/java/app/getmirza/keyboard/billing/MyketSubscriptionActivity.kt").readText()
        assertFalse(source.contains("CoinPacks"))
        assertTrue(source.contains("SubscriptionPlans.all"))
    }

    @Test
    fun `the Myket purchase screen survives rotation and theme changes`() {
        val screen = manifest("src/myket/AndroidManifest.xml").getElementsByTagName("activity").item(0) as org.w3c.dom.Element
        val changes = screen.getAttributeNS(ns, "configChanges").split('|').toSet()
        assertTrue(changes.toString(), changes.containsAll(setOf("orientation", "screenSize", "uiMode", "locale")))
    }

    @Test
    fun `each store billing library stays in only its own build`() {
        val gradle = File("build.gradle.kts").readText()
        assertTrue(gradle.contains("\"myketImplementation\"(\"com.github.myketstore:myket-billing-client:1.19\")"))
        assertFalse(Regex("(?m)^\\s*(implementation|bazaarImplementation)\\([^\\n]*myket-billing-client").containsMatchIn(gradle))
        assertFalse(gradle.contains("\"bazaarImplementation\"(\"com.github.myketstore:myket-billing-client"))
        assertTrue(gradle.contains("\"bazaarImplementation\"(\"com.github.cafebazaar.Poolakey:poolakey:2.3.0\")"))
        assertFalse(Regex("(?m)^\\s*(implementation|myketImplementation)\\([^\\n]*Poolakey").containsMatchIn(gradle))
        assertFalse(gradle.contains("\"myketImplementation\"(\"com.github.cafebazaar.Poolakey"))
        assertTrue(gradle.contains("getByName(\"myket\").manifest.srcFile(\"src/myket/AndroidManifest.xml\")"))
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
