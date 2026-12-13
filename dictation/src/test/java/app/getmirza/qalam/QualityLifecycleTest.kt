package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.Executor

/** Sign-out drops the account's queue; the account (signedIn) is read only when it is needed. */
class QualityLifecycleTest {
    private class Rig(signedIn: () -> Boolean = { true }, consent: () -> Boolean = { true }) {
        val clock = FakeQualityClock()
        val store = MemoryQualityStore()
        val sent = mutableListOf<String>()
        var accept = false
        private var ids = 0
        val t = QualityTelemetry(
            flagEnabled = { true }, consent = consent, signedIn = signedIn, keyboard = QualityConfig.KEYBOARD_FULL,
            appVersion = "1.0.37", clock = clock, store = store,
            send = { sent += it; accept }, newId = { uuidOf(++ids) }, worker = Executor { it.run() },
        )

        fun typeOnePeriod(at: Long) {
            clock.now = at
            t.typed("س")
            clock.now = at + 100
            t.inputEnded()
        }
    }

    @Test fun signOutDropsTheQueuedBatchSoANewAccountSendsNone() {
        val r = Rig()
        r.typeOnePeriod(0) // offline: stays queued
        check(r.store.text != null) { "the offline batch is saved" }
        r.t.signedOut()
        assertNull(r.store.text)
        r.accept = true
        r.typeOnePeriod(120_000)
        // Only the period after sign-out is sent: its typing summary and trace, not the old account's.
        assertEquals(2, r.sent.last().split("\"id\"").size - 1)
    }

    @Test fun theAccountIsNotReadBeforeAHookNeedsIt() {
        // A hook with consent off never reaches signedIn (the account store is opened only when needed).
        val r = Rig(signedIn = { error("read before it is needed") }, consent = { false })
        r.typeOnePeriod(0)
        assertEquals(0, r.sent.size)
    }
}
