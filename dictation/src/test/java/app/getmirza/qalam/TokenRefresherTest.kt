package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The sign-in is renewed by one caller at a time for the whole app. The server accepts a refresh token once and
 * rejects it after (it hands out a new one); two parts of the app renewing together made the second one "rejected",
 * and the app signed the user out (2 Nov 06:22 and 3 Nov 04:40: two renewals 80 ms apart, the second 400).
 */
class TokenRefresherTest {
    /** A fake sign-in server: each refresh token works once and is replaced. */
    private class Server {
        var current = "r1"
        val calls = AtomicInteger()
        fun exchange(refresh: String): TokenRefresher.Exchange {
            calls.incrementAndGet()
            Thread.sleep(30) // a real round trip, so callers overlap
            synchronized(this) {
                if (refresh != current) return TokenRefresher.Exchange.Rejected
                val n = calls.get()
                current = "r${n + 1}"
                return TokenRefresher.Exchange.Ok(UssoTokens("a${n + 1}", current))
            }
        }
    }

    private class Store(var access: String = "expired", var refresh: String = "r1", var signedOut: Int = 0)

    private fun refresher(server: Server, store: Store) = TokenRefresher(
        read = { store.access to store.refresh },
        valid = { it.startsWith("a") },
        exchange = server::exchange,
        save = { t -> store.access = t.access; store.refresh = t.refresh },
        signOut = { store.signedOut++; store.access = ""; store.refresh = "" },
    )

    @Test
    fun `many parts asking at once renew only once and nobody is signed out`() {
        val server = Server()
        val store = Store()
        // Separate instances, as each MirzaApi has its own: the lock must be shared by all of them.
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val results = (1..8).map { pool.submit<String> { start.await(); refresher(server, store).accessToken() } }
        start.countDown()
        val tokens = results.map { it.get(5, TimeUnit.SECONDS) }
        pool.shutdown()

        assertEquals(1, server.calls.get())
        assertEquals(0, store.signedOut)
        assertTrue(tokens.all { it == store.access })
    }

    @Test
    fun `a still valid token is used without asking the server`() {
        val server = Server()
        val store = Store(access = "a0")
        assertEquals("a0", refresher(server, store).accessToken())
        assertEquals(0, server.calls.get())
    }

    @Test
    fun `rejected because another renewal already replaced the token, it tries again with the new one`() {
        val server = Server()
        val store = Store()
        var first = true
        val r = TokenRefresher(
            read = { store.access to store.refresh },
            valid = { it.startsWith("a") },
            exchange = { refresh ->
                if (first) {
                    first = false
                    // Somewhere else the token was renewed in the meantime (another process, an older version).
                    server.exchange(refresh).also { store.refresh = server.current; store.access = "expired" }
                    TokenRefresher.Exchange.Rejected
                } else server.exchange(refresh)
            },
            save = { t -> store.access = t.access; store.refresh = t.refresh },
            signOut = { store.signedOut++ },
        )
        assertTrue(r.accessToken().startsWith("a"))
        assertEquals(0, store.signedOut)
    }

    @Test
    fun `a token the server really refuses signs out once and says so`() {
        val store = Store(refresh = "dead")
        val r = TokenRefresher(
            read = { store.access to store.refresh },
            valid = { it.startsWith("a") },
            exchange = { TokenRefresher.Exchange.Rejected },
            save = { },
            signOut = { store.signedOut++; store.refresh = "" },
        )
        try {
            r.accessToken()
            fail("expected a sign-in error")
        } catch (e: ApiException) {
            assertEquals(401, e.code)
        }
        assertEquals(1, store.signedOut)
    }

    @Test
    fun `no internet is not a sign-out`() {
        val store = Store()
        val r = TokenRefresher(
            read = { store.access to store.refresh },
            valid = { it.startsWith("a") },
            exchange = { throw java.io.IOException("Connection reset") },
            save = { },
            signOut = { store.signedOut++ },
        )
        try {
            r.accessToken()
            fail("expected the network error")
        } catch (e: java.io.IOException) {
            assertTrue(e !is ApiException || e.code != 401)
        }
        assertEquals(0, store.signedOut)
        assertEquals("r1", store.refresh)
    }

    @Test
    fun `a sign-out during the renewal is not undone by its answer`() {
        // Owner, 16 Dec 2026: signed out, closed and opened the app, and was signed in again.
        val store = Store()
        val slow = TokenRefresher(
            read = { store.access to store.refresh },
            valid = { it.startsWith("a") },
            exchange = { store.access = ""; store.refresh = ""; TokenRefresher.Exchange.Ok(UssoTokens("a2", "r2")) },
            save = { t -> store.access = t.access; store.refresh = t.refresh },
            signOut = { store.access = ""; store.refresh = "" },
        )
        try {
            slow.accessToken()
            fail("a signed-out app has no token")
        } catch (e: ApiException) {
            assertEquals(401, e.code)
        }
        assertEquals("", store.refresh)
        assertEquals("", store.access)
    }
}
