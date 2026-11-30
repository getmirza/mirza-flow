package app.getmirza.qalam

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertEquals
import org.junit.Test

/** The sign-in's tokens are saved by the first step; a failed check after them does not undo the sign-in (owner's report: «خطا» while signed in). */
class SignInCompletionTest {
    @Test fun `a token step that fails is a failed sign-in, and the check does not run`() {
        val checks = mutableListOf<String>()
        val failure = IllegalStateException("tokens")
        val got = SignIn.runSignIn({ throw failure }, { checks.add("check") }, { checks.add("reported") })
        assertSame(failure, got)
        assertEquals(emptyList<String>(), checks)
    }

    @Test fun `tokens saved and the check passes is signed in with nothing reported`() {
        val reported = mutableListOf<Throwable>()
        assertNull(SignIn.runSignIn({}, {}, { reported.add(it) }))
        assertEquals(emptyList<Throwable>(), reported)
    }

    @Test fun `tokens saved and the check fails is still signed in, and the check problem is reported`() {
        val boom = IllegalStateException("ping")
        val reported = mutableListOf<Throwable>()
        assertNull(SignIn.runSignIn({}, { throw boom }, { reported.add(it) }))
        assertEquals(listOf(boom), reported)
    }
}
