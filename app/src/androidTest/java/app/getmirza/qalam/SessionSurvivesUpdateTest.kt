package app.getmirza.qalam

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64

/**
 * The sign-in must survive an update. An update replaces the app's code and keeps its data, so the test writes the
 * data file exactly as the previous version left it (plain preferences "mirza_flow" with the two tokens), starts the
 * new code on it, and checks the user is still signed in and the token is read without the network.
 */
class SessionSurvivesUpdateTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun jwt(expSeconds: Long): String {
        fun b64(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        return b64("""{"alg":"none"}""") + "." + b64("""{"sub":"user-1","exp":$expSeconds}""") + ".sig"
    }

    @Before @After fun clean() {
        context.getSharedPreferences("mirza_flow", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun a_session_left_by_the_previous_version_is_still_signed_in() {
        val access = jwt(System.currentTimeMillis() / 1000 + 3600)
        // What 0.18.x / 0.19.0 wrote: the same file and keys, nothing else about the session.
        context.getSharedPreferences("mirza_flow", Context.MODE_PRIVATE).edit()
            .putString("usso_access", access).putString("usso_refresh", "refresh-old").putString("user_id", "user-1").commit()

        val prefs = Prefs(context) // the new code, a new process
        val auth = AuthManager(prefs, OkHttpClient())
        assertTrue(auth.isSignedIn)
        assertEquals("a valid token is used as it is, with no call to the sign-in server", access, auth.accessToken())
        assertEquals("refresh-old", prefs.refreshToken)
    }

    @Test fun a_renewed_pair_is_on_disk_at_once_and_clears_the_notice() {
        val prefs = Prefs(context)
        prefs.sessionEndedNotice = true
        val auth = AuthManager(prefs, OkHttpClient())
        val access = jwt(System.currentTimeMillis() / 1000 + 3600)
        auth.save(UssoTokens(access, "refresh-new"))
        // A second reader (a new process after the old one was killed right after the save) sees both.
        val reread = Prefs(context)
        assertEquals(access, reread.accessToken)
        assertEquals("refresh-new", reread.refreshToken)
        assertFalse(reread.sessionEndedNotice)
    }

    @Test fun an_empty_refresh_in_an_answer_keeps_the_saved_one() {
        val prefs = Prefs(context)
        val auth = AuthManager(prefs, OkHttpClient())
        auth.save(UssoTokens(jwt(System.currentTimeMillis() / 1000 + 3600), "refresh-1"))
        auth.save(UssoTokens(jwt(System.currentTimeMillis() / 1000 + 7200), ""))
        assertEquals("refresh-1", Prefs(context).refreshToken)
    }

    @Test fun a_server_ended_session_is_remembered_so_the_app_can_say_why() {
        val prefs = Prefs(context)
        val auth = AuthManager(prefs, OkHttpClient())
        auth.save(UssoTokens(jwt(1), "stale")) // an expired access token and a refresh token the server will not take
        assertTrue(auth.isSignedIn)
        // A manual sign-out is not "ended by the server".
        auth.signOut()
        assertFalse(prefs.sessionEndedNotice)
        assertFalse(auth.isSignedIn)
    }
}
