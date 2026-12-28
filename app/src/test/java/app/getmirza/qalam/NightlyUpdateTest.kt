package app.getmirza.qalam

import android.app.Activity
import android.os.Looper
import android.util.Base64
import android.view.View
import android.widget.TextView
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/** «بررسی به‌روزرسانی» from the tap to its answer, against a small server: who is offered a nightly version. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class NightlyUpdateTest {
    private val answers = HashMap<String, String>()
    private val asked = CopyOnWriteArrayList<String>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            asked += x.requestURI.path
            val b = answers[x.requestURI.path]?.toByteArray()
            x.sendResponseHeaders(if (b == null) 500 else 200, (b ?: ByteArray(1)).size.toLong())
            x.responseBody.use { it.write(b ?: ByteArray(1)) }
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val betaUrl = AppIdentity.betaUpdateUrl
    private lateinit var prefs: Prefs
    private lateinit var activity: Activity

    private fun list(version: String) = """{"latest_version":"$version","update_url":"https://getmirza.ir/app/beta/mirza-qalam-$version.apk","sha256":"${"a".repeat(64)}"}"""

    @Before fun start() {
        AppIdentity.versionName = "0.32.0"
        AppIdentity.updateChannel = "stable"
        AppIdentity.alphaUpdateUrl = "$base/alpha.json"
        AppIdentity.betaUpdateUrl = "$base/beta.json"
        answers["/dictation/config"] = list("0.25.1")
        answers["/alpha.json"] = list("0.33.0")
        answers["/beta.json"] = list("0.27.2")
        prefs = Prefs(RuntimeEnvironment.getApplication()).apply { apiBase = base }
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    }

    @After fun stop() {
        server.stop(0)
        AppIdentity.versionName = "unknown"
        AppIdentity.alphaUpdateUrl = ""
        AppIdentity.betaUpdateUrl = betaUrl
        AppIdentity.updateChannel = "stable"
        AppIdentity.storeBuild = false
    }

    private fun signIn() {
        val claims = Base64.encodeToString("""{"exp":${System.currentTimeMillis() / 1000 + 3600}}""".toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        prefs.accessToken = "h.$claims.s"
        prefs.userId = "u1"
    }

    private fun switch(on: Boolean) { answers["/dictation/developer"] = """{"developer":false,"alpha_updates":$on}""" }

    private fun check(): UpdateCheck.Offer? {
        asked.clear()
        var offer: UpdateCheck.Offer? = null
        AppUpdater(activity, { it.run() }, MirzaApi(prefs), onOffer = { offer = it }).check(manual = true)
        shadowOf(Looper.getMainLooper()).idle()
        return offer
    }

    private fun said() = activity.window.decorView.findViewWithTag<View>("mirza-snack").let { (it as TextView).text.toString() }

    @Test fun `an account with the switch is offered the nightly version, also in a public build`() {
        signIn(); switch(true)
        val offer = check()!!
        assertEquals("0.33.0", offer.version)
        assertEquals(UpdateCheck.ALPHA, offer.channel)
        assertTrue(prefs.alphaUpdates)
    }

    @Test fun `everyone else sees only the public version, and the nightly list is not even read`() {
        assertNull(check()) // signed out: nothing about the account is asked
        assertFalse("/dictation/developer" in asked)
        signIn(); switch(false)
        assertNull(check())
        assertFalse("/alpha.json" in asked)
        assertFalse(said().contains("شبانه"))
    }

    @Test fun `a store build never offers a nightly version`() {
        signIn(); switch(true); AppIdentity.storeBuild = true
        assertNull(check())
        assertFalse("/alpha.json" in asked)
    }

    @Test fun `a newer public version wins over the nightly one`() {
        signIn(); switch(true); answers["/dictation/config"] = list("0.34.0")
        assertEquals(UpdateCheck.STABLE, check()!!.channel)
    }

    @Test fun `with nothing newer it says the nightly versions were looked at`() {
        signIn(); switch(true); answers["/alpha.json"] = list("0.32.0")
        assertNull(check())
        assertTrue(said().contains("تازه‌ترین") && said().contains("شبانه"))
    }

    @Test fun `an unread nightly list is not «you have the latest»`() {
        signIn(); switch(true); answers.remove("/alpha.json")
        assertNull(check())
        assertTrue(said().contains("شبانه بررسی نشد"))
    }

    @Test fun `signing out takes the nightly offer away, and another account does not get it`() {
        signIn(); switch(true)
        val api = MirzaApi(prefs)
        val offers = ArrayList<UpdateCheck.Offer?>()
        val updater = AppUpdater(activity, { it.run() }, api, onOffer = { offers += it })
        updater.check(manual = true); shadowOf(Looper.getMainLooper()).idle()
        updater.accountChanged() // the same account: it stays
        assertEquals("0.33.0", offers.single()!!.version)
        api.auth.signOut(); updater.accountChanged()
        assertNull(offers.last())
        signIn(); prefs.userId = "u2"; answers.remove("/dictation/developer")
        assertNull(check())
    }

    @Test fun `an answer that arrives after signing out offers nothing`() {
        signIn(); switch(true)
        var offer: UpdateCheck.Offer? = null
        AppUpdater(activity, { it.run() }, MirzaApi(prefs), onOffer = { offer = it }).check(manual = true)
        MirzaApi(prefs).auth.signOut() // the check is done, its result waits for the main thread
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(offer)
    }

    @Test fun `a version the public list calls too old must update, also to a nightly one`() {
        signIn(); switch(true)
        answers["/dictation/config"] = """{"latest_version":"0.32.5","min_version":"0.32.5","update_url":"https://getmirza.ir/app/x.apk","sha256":"${"b".repeat(64)}"}"""
        val offer = check()!!
        assertEquals("0.33.0", offer.version)
        assertTrue(offer.required)
    }

    @Test fun `the switch is kept while the server is silent, and goes with the account`() {
        signIn(); switch(true); check()
        answers.remove("/dictation/developer")
        assertEquals("0.33.0", check()!!.version)
        MirzaApi(prefs).auth.signOut()
        assertFalse(prefs.alphaUpdates)
        assertNull(check())
    }
}
