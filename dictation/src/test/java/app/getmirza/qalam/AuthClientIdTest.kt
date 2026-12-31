package app.getmirza.qalam

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.Base64

/**
 * Each app signs in under its own name at the sign-in server (the keyboard as "mirza-keyboard", the full app as
 * "mirza-flow"), and a session is renewed under the name it was signed in with. A phone signed in before the keyboard
 * had its own name has no saved name: it renews as "mirza-flow", so nobody is signed out by the update.
 */
class AuthClientIdTest {
    @After
    fun back() {
        AppIdentity.clientId = "mirza-flow"
    }

    /** The app's settings file, in memory. */
    private fun memoryPrefs(values: MutableMap<String, Any?>): Prefs {
        val loader = javaClass.classLoader
        val editor = Proxy.newProxyInstance(loader, arrayOf(SharedPreferences.Editor::class.java)) { proxy, method, args ->
            when {
                method.name.startsWith("put") -> proxy.also { values[args[0] as String] = args[1] }
                method.name == "remove" -> proxy.also { values.remove(args[0] as String) }
                method.name == "commit" -> true
                else -> null
            }
        }
        val store = Proxy.newProxyInstance(loader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
            if (method.name == "edit") editor else values[args[0] as String] ?: args[1]
        } as SharedPreferences
        return Prefs(object : ContextWrapper(null) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = store
        })
    }

    private fun jwt(expSeconds: Long): String {
        fun b64(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        return b64("""{"alg":"none"}""") + "." + b64("""{"sub":"user-1","exp":$expSeconds}""") + ".sig"
    }

    private val now = System.currentTimeMillis() / 1000

    /** A fake sign-in server: answers every request with a new pair and keeps what each request sent. */
    private class Server(private val access: String) {
        val forms = mutableListOf<Map<String, String>>()
        val http: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val body = chain.request().body as FormBody
            forms += (0 until body.size).associate { body.name(it) to body.value(it) }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"access_token":"$access","refresh_token":"refresh-new"}""".toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
    }

    @Test
    fun `a refused renewal while the person is in Telegram keeps the sign-in under way`() {
        val values = mutableMapOf<String, Any?>("usso_access" to jwt(now - 10), "usso_refresh" to "refresh-dead")
        val refusing = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(400).message("Bad Request")
                .body("""{"error":"invalid_grant"}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val prefs = memoryPrefs(values)
        prefs.oauthState = "state-1"
        prefs.oauthCodeVerifier = "verifier-1"
        runCatching { AuthManager(prefs, refusing).accessToken() }

        assertEquals("", values["usso_refresh"])
        assertEquals("state-1", prefs.oauthState)
        assertEquals("verifier-1", prefs.oauthCodeVerifier)
    }

    @Test
    fun `the full app signs in as mirza-flow and the keyboard app as mirza-keyboard`() {
        assertEquals("mirza-flow", AuthManager.CLIENT_ID)
        AppIdentity.clientId = "mirza-keyboard"
        assertEquals("mirza-keyboard", AuthManager.CLIENT_ID)
    }

    @Test
    fun `a sign-in in the keyboard app is made and saved as mirza-keyboard`() {
        AppIdentity.clientId = "mirza-keyboard"
        val values = mutableMapOf<String, Any?>()
        val server = Server(jwt(now + 3600))
        AuthManager(memoryPrefs(values), server.http).exchangeCode("code-1", "verifier-1")

        assertEquals("authorization_code", server.forms.single()["grant_type"])
        assertEquals("mirza-keyboard", server.forms.single()["client_id"])
        assertEquals("mirza-keyboard", values["usso_client_id"])
        assertEquals("refresh-new", values["usso_refresh"])
    }

    @Test
    fun `a sign-in in the full app is made and saved as mirza-flow`() {
        val values = mutableMapOf<String, Any?>()
        val server = Server(jwt(now + 3600))
        AuthManager(memoryPrefs(values), server.http).exchangeCode("code-1", "verifier-1")

        assertEquals("mirza-flow", server.forms.single()["client_id"])
        assertEquals("mirza-flow", values["usso_client_id"])
    }

    @Test
    fun `a renewal uses the saved name, whatever the app's own name is`() {
        val values = mutableMapOf<String, Any?>("usso_access" to jwt(now - 10), "usso_refresh" to "refresh-old", "usso_client_id" to "mirza-keyboard")
        val server = Server(jwt(now + 3600))
        AuthManager(memoryPrefs(values), server.http).accessToken()

        assertEquals("refresh_token", server.forms.single()["grant_type"])
        assertEquals("mirza-keyboard", server.forms.single()["client_id"])
        assertEquals("mirza-keyboard", values["usso_client_id"])
    }

    @Test
    fun `a session from before the keyboard had its own name is renewed as mirza-flow and stays so`() {
        AppIdentity.clientId = "mirza-keyboard"
        val values = mutableMapOf<String, Any?>("usso_access" to jwt(now - 10), "usso_refresh" to "refresh-old")
        val server = Server(jwt(now + 3600))
        val auth = AuthManager(memoryPrefs(values), server.http)
        auth.accessToken()

        assertEquals("mirza-flow", server.forms.single()["client_id"])
        assertEquals("refresh-new", values["usso_refresh"])
        // The renewed pair still belongs to mirza-flow: the next renewal must not go out as mirza-keyboard.
        values["usso_access"] = jwt(now - 10)
        auth.accessToken()
        assertEquals("mirza-flow", server.forms.last()["client_id"])
    }

    @Test
    fun `signing out forgets the saved name, so the next sign-in starts clean`() {
        AppIdentity.clientId = "mirza-keyboard"
        val values = mutableMapOf<String, Any?>()
        val server = Server(jwt(now + 3600))
        val prefs = memoryPrefs(values)
        val auth = AuthManager(prefs, server.http)
        auth.exchangeCode("code-1", "verifier-1")
        prefs.spellMarks = true
        auth.signOut()

        assertFalse("the next account does not inherit the red line", prefs.spellMarks)
        assertEquals("", prefs.sessionClientId)
        assertEquals("", prefs.refreshToken)
    }
}
