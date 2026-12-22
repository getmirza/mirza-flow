package app.getmirza.qalam

import android.content.ContextWrapper
import android.content.SharedPreferences
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Proxy
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import java.util.Date

/**
 * The refresh token is bound to a key of this phone (RFC 9449, DPoP): every request to the sign-in server's token
 * endpoint carries a proof signed by that key. A server that binds the token no longer has to replace it at each
 * renewal, so a lost answer cannot sign the person out. Today's server ignores the proof and still replaces the token;
 * the app must work with both.
 */
class DpopTest {
    private val now = System.currentTimeMillis() / 1000

    // ---- The proof itself ------------------------------------------------------------------------------

    @Test
    fun `a proof names the request, the time and the key, and the key's signature is right`() {
        val keys = Keys()
        val proof = Dpop(keys, memoryPrefs(mutableMapOf()), now = { 1_700_000_000_000 }).proof("POST", AuthManager.TOKEN_URL)
        val (header, claims) = read(proof)

        assertEquals("dpop+jwt", header.getString("typ"))
        assertEquals("ES256", header.getString("alg"))
        val jwk = header.getJSONObject("jwk")
        assertEquals(setOf("kty", "crv", "x", "y"), jwk.keys().asSequence().toSet()) // the public half only
        assertEquals("EC", jwk.getString("kty"))
        assertEquals("P-256", jwk.getString("crv"))
        assertEquals("POST", claims.getString("htm"))
        assertEquals(AuthManager.TOKEN_URL, claims.getString("htu"))
        assertEquals(1_700_000_000L, claims.getLong("iat"))
        assertTrue(claims.getString("jti").length >= 16)
        assertFalse(claims.has("nonce"))
        assertTrue("signed by the key in its header", signedByItsKey(proof))
        assertEquals("that key is this phone's", point(keys.current.public), point(jwk))
    }

    @Test
    fun `no two proofs are the same`() {
        val dpop = Dpop(Keys(), memoryPrefs(mutableMapOf()))
        assertNotEquals(read(dpop.proof("POST", "https://a/t")).second.getString("jti"), read(dpop.proof("POST", "https://a/t")).second.getString("jti"))
    }

    @Test
    fun `a signature is the two 32-byte numbers, whatever their length was`() {
        fun der(r: ByteArray, s: ByteArray) = byteArrayOf(0x30, (r.size + s.size + 4).toByte(), 0x02, r.size.toByte()) + r + byteArrayOf(0x02, s.size.toByte()) + s
        val long = byteArrayOf(0) + ByteArray(32) { 0xFF.toByte() } // a leading zero keeps it positive
        val short = byteArrayOf(7)
        val jose = joseSignature(der(long, short))
        assertEquals(64, jose.size)
        assertTrue(jose.copyOfRange(0, 32).all { it == 0xFF.toByte() })
        assertEquals(BigInteger.valueOf(7), BigInteger(1, jose.copyOfRange(32, 64)))
    }

    // ---- Every token request carries one ---------------------------------------------------------------

    @Test
    fun `a sign-in and a renewal both carry a proof, and today's server that replaces the token still works`() {
        val values = mutableMapOf<String, Any?>()
        val server = Server { _, _ -> ok(refresh = "refresh-new") }
        val keys = Keys()
        val auth = auth(values, server, keys)

        auth.exchangeCode("code-1", "verifier-1")
        values["usso_access"] = jwt(now - 10)
        values["usso_refresh"] = "refresh-old"
        auth.accessToken()

        assertEquals(listOf("authorization_code", "refresh_token"), server.grants)
        server.proofs.forEach { proof ->
            assertTrue(signedByItsKey(proof!!))
            assertEquals("one key for this install", point(keys.current.public), point(read(proof).first.getJSONObject("jwk")))
        }
        assertEquals("the server's new refresh token is saved", "refresh-new", values["usso_refresh"])
        assertEquals(1, keys.made)
    }

    @Test
    fun `an answer with no new refresh token keeps the one the phone has`() {
        val values = mutableMapOf<String, Any?>("usso_access" to jwt(now - 10), "usso_refresh" to "refresh-bound")
        val server = Server { _, _ -> ok(refresh = null) }
        val auth = auth(values, server)

        assertTrue(auth.accessToken().isNotEmpty())
        assertEquals("refresh-bound", values["usso_refresh"])
        values["usso_access"] = jwt(now - 10)
        auth.accessToken() // and it renews again with the same token
        assertEquals("refresh-bound", server.forms.last()["refresh_token"])
        assertTrue(auth.isSignedIn)
    }

    @Test
    fun `with no key store at all the proof is still sent, by a key kept on the phone, and the fallback is counted`() {
        // On the JVM there is no Android Keystore: this is the path of a phone whose Keystore cannot make a key.
        val values = mutableMapOf<String, Any?>("usso_access" to jwt(now - 10), "usso_refresh" to "refresh-old")
        val server = Server { _, _ -> ok(refresh = null) }
        val events = mutableListOf<String>()
        val prefs = memoryPrefs(values)
        AuthManager(prefs, server.http, Dpop(AndroidDpopKeys(prefs) { name, _ -> events += name }, prefs)).accessToken()
        values["usso_access"] = jwt(now - 10)
        AuthManager(prefs, server.http).accessToken() // another part of the app, later

        assertEquals(2, server.proofs.size)
        assertTrue(server.proofs.all { signedByItsKey(it!!) })
        assertEquals("the same key both times", point(read(server.proofs[0]!!).first.getJSONObject("jwk")), point(read(server.proofs[1]!!).first.getJSONObject("jwk")))
        assertEquals(listOf("auth_dpop_key_fallback"), events)
    }

    // ---- The server asks for its nonce ------------------------------------------------------------------

    @Test
    fun `the server asks for a nonce - the request is sent once more with it, and later proofs keep it`() {
        val values = mutableMapOf<String, Any?>("usso_access" to jwt(now - 10), "usso_refresh" to "refresh-bound")
        val server = Server { n, _ -> if (n == 1) refused("use_dpop_nonce", nonce = "nonce-1") else ok(refresh = null) }
        val events = mutableListOf<String>()
        val auth = auth(values, server, events = events)

        assertTrue(auth.accessToken().isNotEmpty())
        assertEquals(2, server.proofs.size)
        assertFalse(read(server.proofs[0]!!).second.has("nonce"))
        assertEquals("nonce-1", read(server.proofs[1]!!).second.getString("nonce"))
        assertEquals("refresh-bound", values["usso_refresh"])
        assertEquals(listOf("auth_dpop_retry nonce refresh_token"), events)

        values["usso_access"] = jwt(now - 10)
        auth.accessToken()
        assertEquals("no second round trip next time", 3, server.proofs.size)
        assertEquals("nonce-1", read(server.proofs[2]!!).second.getString("nonce"))
    }

    @Test
    fun `a server that keeps asking is asked twice, not for ever, and the person stays signed in`() {
        val values = mutableMapOf<String, Any?>("usso_access" to jwt(now - 10), "usso_refresh" to "refresh-bound")
        var n = 0
        val server = Server { _, _ -> refused("use_dpop_nonce", nonce = "nonce-${++n}") }
        val events = mutableListOf<String>()
        val auth = auth(values, server, events = events)

        try {
            auth.accessToken()
            fail("the renewal did not work")
        } catch (e: IOException) {
            // as network trouble: nothing is lost, the next call tries again
        }
        assertEquals(2, server.proofs.size)
        assertEquals("refresh-bound", values["usso_refresh"])
        assertTrue(auth.isSignedIn)
        assertEquals(listOf("auth_dpop_retry nonce refresh_token", "auth_dpop_proof_refused use_dpop_nonce refresh_token"), events)
    }

    @Test
    fun `a refused refresh token is not sent again because the answer had a nonce`() {
        val values = mutableMapOf<String, Any?>("usso_access" to jwt(now - 10), "usso_refresh" to "refresh-dead")
        val server = Server { _, _ -> refused("invalid_grant", nonce = "nonce-1") }
        val prefs = memoryPrefs(values)
        runCatching { auth(values, server, prefs = prefs).accessToken() }

        assertEquals(1, server.proofs.size)
        assertEquals("", values["usso_refresh"])
        assertTrue("the usual notice", prefs.sessionEndedNotice)
    }

    // ---- The phone's clock is wrong ---------------------------------------------------------------------

    @Test
    fun `a phone whose clock is an hour off is corrected by the server's Date, and stays corrected`() {
        val values = mutableMapOf<String, Any?>("usso_access" to jwt(now - 10), "usso_refresh" to "refresh-bound")
        val phone = (now - 3600) * 1000 // an hour behind
        val server = Server { n, _ -> if (n == 1) refused("invalid_dpop_proof", date = Date(now * 1000)) else ok(refresh = null, date = Date(now * 1000)) }
        val events = mutableListOf<String>()
        val auth = auth(values, server, events = events, clock = { phone })

        // The access token's own check uses the caller's time; only the proof's time is under test here.
        assertTrue(auth.accessToken(nowSeconds = now).isNotEmpty())
        assertEquals(now - 3600, read(server.proofs[0]!!).second.getLong("iat"))
        assertEquals(now, read(server.proofs[1]!!).second.getLong("iat"))
        assertEquals(listOf("auth_dpop_retry clock refresh_token"), events)

        values["usso_access"] = jwt(now - 10)
        auth.accessToken(nowSeconds = now)
        assertEquals("right at the first try next time", 3, server.proofs.size)
        assertEquals(now, read(server.proofs[2]!!).second.getLong("iat"))
    }

    @Test
    fun `a refused proof with nothing new to try is not sent again and does not sign out`() {
        val values = mutableMapOf<String, Any?>("usso_access" to jwt(now - 10), "usso_refresh" to "refresh-bound")
        val server = Server { _, _ -> refused("invalid_dpop_proof", date = Date()) }
        val auth = auth(values, server)

        assertTrue(runCatching { auth.accessToken() }.exceptionOrNull() is IOException)
        assertEquals(1, server.proofs.size)
        assertEquals("refresh-bound", values["usso_refresh"])
    }

    // ---- The key ------------------------------------------------------------------------------------------

    @Test
    fun `a key that fails once is tried again, and stays the phone's key`() {
        val values = mutableMapOf<String, Any?>("usso_access" to jwt(now - 10), "usso_refresh" to "refresh-bound")
        val keys = Keys().apply { failures = 1 }
        val server = Server { _, _ -> ok(refresh = null) }
        val events = mutableListOf<String>()
        auth(values, server, keys, events).accessToken()

        assertEquals(point(keys.first.public), point(read(server.proofs.single()!!).first.getJSONObject("jwk")))
        assertEquals(0, keys.deleted)
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun `a lost key - the request goes out with a new key's proof, the server refuses, and it is an ordinary sign-out`() {
        val values = mutableMapOf<String, Any?>("usso_access" to jwt(now - 10), "usso_refresh" to "refresh-bound")
        val keys = Keys().apply { lost = true }
        // The token is bound to the first key: any other key is refused.
        val server = Server { _, proof -> if (point(read(proof!!).first.getJSONObject("jwk")) == point(keys.first.public)) ok(refresh = null) else refused("invalid_grant") }
        val events = mutableListOf<String>()
        val prefs = memoryPrefs(values)
        val auth = auth(values, server, keys, events, prefs = prefs)

        val error = runCatching { auth.accessToken() }.exceptionOrNull()
        assertEquals(401, (error as ApiException).code)
        assertEquals("asked once, not in a loop", 1, server.proofs.size)
        assertTrue("the request still had a proof", signedByItsKey(server.proofs.single()!!))
        assertNotEquals(point(keys.first.public), point(read(server.proofs.single()!!).first.getJSONObject("jwk")))
        assertFalse(auth.isSignedIn)
        assertTrue("the usual notice", prefs.sessionEndedNotice)
        assertEquals(listOf("auth_dpop_proof_failed DpopKeyLost"), events)
    }

    @Test
    fun `a key that is there but will not sign now is kept - no request goes out without a proof, and nobody is signed out`() {
        val values = mutableMapOf<String, Any?>("usso_access" to jwt(now - 10), "usso_refresh" to "refresh-bound")
        val keys = Keys().apply { failures = Int.MAX_VALUE }
        val server = Server { _, _ -> ok(refresh = null) }
        val events = mutableListOf<String>()
        val auth = auth(values, server, keys, events)

        val error = runCatching { auth.accessToken() }.exceptionOrNull()
        assertTrue(error is IOException && error !is ApiException)
        assertTrue(runCatching { auth.exchangeCode("code-1", "verifier-1") }.exceptionOrNull() is IOException)
        assertEquals(0, server.proofs.size)
        assertEquals("the key is not thrown away for a failure that may pass", 0, keys.deleted)
        assertEquals("refresh-bound", values["usso_refresh"])
        assertTrue(auth.isSignedIn)
        assertEquals(listOf("auth_dpop_proof_failed IllegalStateException", "auth_dpop_proof_failed IllegalStateException"), events)

        keys.failures = 0 // the Keystore answers again: the same key, the same session
        assertTrue(auth.accessToken().isNotEmpty())
        assertEquals(point(keys.first.public), point(read(server.proofs.single()!!).first.getJSONObject("jwk")))
    }

    @Test
    fun `a sign-out during a sign-in does not wait and keeps the key the new session is bound to`() {
        val values = mutableMapOf<String, Any?>()
        val keys = Keys()
        lateinit var auth: AuthManager
        lateinit var signOut: Thread
        val server = Server { _, _ ->
            // The proof is at the server; the sign-out comes before the answer is saved.
            signOut = Thread { auth.signOut() }.apply { start(); join(2_000) }
            assertFalse("a sign-out never waits for the network", signOut.isAlive)
            ok(refresh = "refresh-new")
        }
        auth = auth(values, server, keys)

        auth.exchangeCode("code-1", "verifier-1")
        signOut.join(5_000)
        assertTrue("the sign-in under way is kept", auth.isSignedIn)
        assertEquals(0, keys.deleted)
    }

    @Test
    fun `signing out deletes the key, and the next sign-in has a new one`() {
        val values = mutableMapOf<String, Any?>()
        val keys = Keys()
        val server = Server { _, _ -> ok(refresh = "refresh-new") }
        val auth = auth(values, server, keys)

        auth.exchangeCode("code-1", "verifier-1")
        auth.signOut()
        assertEquals(1, keys.deleted)
        auth.exchangeCode("code-2", "verifier-2")
        assertNotEquals(point(read(server.proofs[0]!!).first.getJSONObject("jwk")), point(read(server.proofs[1]!!).first.getJSONObject("jwk")))
    }

    @Test
    fun `no event and no error says anything of the key or the tokens`() {
        val values = mutableMapOf<String, Any?>("usso_access" to jwt(now - 10), "usso_refresh" to "refresh-bound")
        val keys = Keys().apply { failures = Int.MAX_VALUE }
        val events = mutableListOf<String>()
        val error = runCatching { auth(values, Server { _, _ -> ok(refresh = null) }, keys, events).accessToken() }.exceptionOrNull()!!
        (events + error.toString() + error.cause.toString()).forEach { said ->
            assertFalse(said, said.contains("refresh-bound") || said.contains("secret"))
        }
    }

    // ---- Helpers ------------------------------------------------------------------------------------------

    /** The phone's key store, in memory. [failures] calls of [key] throw first (a busy Keystore); [lost]: the key is gone. */
    private class Keys : DpopKeys {
        var current: KeyPair = pair()
        val first: KeyPair = current
        var made = 1
        var failures = 0
        var lost = false
        var deleted = 0
        private var gone = false

        override fun key(): KeyPair {
            if (lost) throw DpopKeyLost()
            if (failures > 0) { failures--; throw IllegalStateException("secret key material must not be told") }
            if (gone) { current = pair(); made++; gone = false }
            return current
        }

        override fun delete() { deleted++; gone = true; lost = false }

        private companion object {
            fun pair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        }
    }

    private class Answer(val code: Int, val body: String, val date: Date?, val nonce: String?)

    private fun ok(refresh: String?, date: Date? = null) = Answer(
        200, JSONObject().put("access_token", jwt(now + 3600)).put("token_type", "Bearer").apply { if (refresh != null) put("refresh_token", refresh) }.toString(), date, null,
    )

    private fun refused(error: String, date: Date? = null, nonce: String? = null) = Answer(400, """{"error":"$error"}""", date, nonce)

    /** A fake sign-in server: keeps each request's form and proof, and answers what [answer] says (request number from 1, its proof). */
    private class Server(private val answer: (Int, String?) -> Answer) {
        val forms = mutableListOf<Map<String, String>>()
        val proofs = mutableListOf<String?>()
        val grants get() = forms.map { it["grant_type"] }
        val http: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val body = chain.request().body as FormBody
            forms += (0 until body.size).associate { body.name(it) to body.value(it) }
            // Never absent: a request without a proof fails the test at once.
            assertEquals("exactly one DPoP header", 1, chain.request().headers("DPoP").size)
            proofs += chain.request().header("DPoP")
            val a = answer(proofs.size, proofs.last())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(a.code).message("x")
                .body(a.body.toResponseBody("application/json".toMediaType()))
                .apply { if (a.date != null) header("Date", okhttp3.Headers.Builder().add("Date", a.date).build()["Date"]!!) }
                .apply { if (a.nonce != null) header("DPoP-Nonce", a.nonce) }
                .build()
        }.build()
    }

    private fun auth(
        values: MutableMap<String, Any?>,
        server: Server,
        keys: DpopKeys = Keys(),
        events: MutableList<String> = mutableListOf(),
        prefs: Prefs = memoryPrefs(values),
        clock: () -> Long = { System.currentTimeMillis() },
    ) = AuthManager(prefs, server.http, Dpop(keys, prefs, now = clock, pause = {}, event = { name, props -> events += (listOf(name) + props.values).joinToString(" ") }))

    private fun b64(part: String) = Base64.getUrlDecoder().decode(part)

    private fun read(proof: String): Pair<JSONObject, JSONObject> {
        val parts = proof.split('.')
        assertEquals(3, parts.size)
        return JSONObject(String(b64(parts[0]))) to JSONObject(String(b64(parts[1])))
    }

    private val p256: ECParameterSpec = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }.getParameterSpec(ECParameterSpec::class.java)

    /** Checked as a server does: with the public key in the proof's own header, over its first two parts. */
    private fun signedByItsKey(proof: String): Boolean {
        val jwk = read(proof).first.getJSONObject("jwk")
        assertEquals("coordinates are 32 bytes", 32, b64(jwk.getString("x")).size)
        assertEquals(32, b64(jwk.getString("y")).size)
        val key = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point(jwk), p256))
        val signature = b64(proof.substringAfterLast('.'))
        assertEquals("r and s, 32 bytes each (RFC 7518)", 64, signature.size)
        return Signature.getInstance("SHA256withECDSAinP1363Format").run {
            initVerify(key)
            update(proof.substringBeforeLast('.').toByteArray(Charsets.US_ASCII))
            verify(signature)
        }
    }

    private fun point(jwk: JSONObject) = ECPoint(BigInteger(1, b64(jwk.getString("x"))), BigInteger(1, b64(jwk.getString("y"))))

    private fun point(key: java.security.PublicKey) = (key as java.security.interfaces.ECPublicKey).w

    private fun jwt(expSeconds: Long): String {
        fun b64(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        return b64("""{"alg":"none"}""") + "." + b64("""{"sub":"user-1","exp":$expSeconds}""") + ".sig"
    }

    /** The app's settings file, in memory (as in AuthClientIdTest). */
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
}
