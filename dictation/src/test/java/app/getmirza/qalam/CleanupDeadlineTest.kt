package app.getmirza.qalam

import android.content.ContextWrapper
import android.content.SharedPreferences
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.io.InterruptedIOException
import java.lang.reflect.Proxy
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * The full keyboard's «مرتب کن» has one 15-second limit for the whole request (spec ب۶). A sign-in renewal runs
 * before the cleanup call, so it must be inside that limit and cancellable too. The voice keyboard passes no limit
 * and no hook, and keeps its behaviour.
 */
class CleanupDeadlineTest {
    private val http = OkHttpClient()
    private fun call() = http.newCall(Request.Builder().url("https://example.invalid/").build())

    @Test
    fun `each call gets only the time left of one limit`() {
        var now = 1_000L
        val deadline = Deadline(15_000) { now }
        val renewal = call()
        deadline.bound(renewal)
        assertEquals(TimeUnit.MILLISECONDS.toNanos(15_000), renewal.timeout().timeoutNanos())
        now += 10_000 // the renewal took 10 s
        val cleanup = call()
        deadline.bound(cleanup)
        assertEquals(TimeUnit.MILLISECONDS.toNanos(5_000), cleanup.timeout().timeoutNanos())
        now += 5_000
        try {
            deadline.bound(call())
            fail("no time left")
        } catch (e: InterruptedIOException) {
            assertEquals("timeout", e.message)
        }
    }

    @Test
    fun `no limit leaves calls as they were`() {
        val c = call()
        Deadline(0) { 0 }.bound(c)
        assertEquals(0, c.timeout().timeoutNanos())
    }

    @Test
    fun `the renewal is not handed out, so a cancel or a time limit cannot cut it and lose the new tokens`() {
        val values = mutableMapOf<String, Any?>("usso_access" to jwt(now - 10), "usso_refresh" to "refresh-old")
        val renewing = OkHttpClient.Builder().addInterceptor { chain ->
            if (chain.call().isCanceled()) throw IOException("Canceled")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"access_token":"${jwt(now + 3600)}","refresh_token":"refresh-new"}""".toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val auth = AuthManager(memoryPrefs(values), renewing)
        var handed: okhttp3.Call? = null
        // The keyboard's «لغو» or its time limit would cancel here; the renewal never reaches the hook.
        assertTrue(auth.accessToken(onCall = { handed = it; it.cancel() }).isNotEmpty())
        assertTrue("the renewal was not handed to the hook", handed == null)
        assertEquals("the new refresh token is saved", "refresh-new", values["usso_refresh"])
        assertTrue(auth.isSignedIn)
    }

    @Test
    fun `closing the keyboard during a renewal does not lose the new tokens`() {
        val values = java.util.concurrent.ConcurrentHashMap<String, Any?>(mapOf("usso_access" to jwt(now - 10), "usso_refresh" to "refresh-old"))
        val sent = java.util.concurrent.CountDownLatch(1)
        val answer = java.util.concurrent.CountDownLatch(1)
        val renewing = OkHttpClient.Builder().addInterceptor { chain ->
            sent.countDown() // the server has the old token: it is used up from here on
            answer.await() // as a socket wait does, this ends with an exception when its thread is interrupted
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"access_token":"${jwt(now + 3600)}","refresh_token":"refresh-new"}""".toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val auth = AuthManager(memoryPrefs(values), renewing)
        val caller = Thread { runCatching { auth.accessToken() } }
        caller.start()
        assertTrue(sent.await(5, java.util.concurrent.TimeUnit.SECONDS))
        caller.interrupt() // what io.shutdownNow() does when the keyboard or the screen closes
        caller.join(5_000)
        answer.countDown()
        val until = System.currentTimeMillis() + 5_000
        while (values["usso_refresh"] != "refresh-new" && System.currentTimeMillis() < until) Thread.sleep(20)
        assertEquals("the new refresh token is saved", "refresh-new", values["usso_refresh"])
    }

    private val now = System.currentTimeMillis() / 1000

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
