package app.getmirza.keyboard.billing

import java.util.concurrent.atomic.AtomicBoolean

/** IabHelper permits one asynchronous operation; keep one helper connection for the whole process as well. */
internal object MyketBillingConnection {
    private val connected = AtomicBoolean(false)

    fun acquire(): Boolean = connected.compareAndSet(false, true)

    fun release() {
        connected.set(false)
    }
}
