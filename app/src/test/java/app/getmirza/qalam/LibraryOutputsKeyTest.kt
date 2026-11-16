package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Owner (2026-11-16): minutes and study notes were missing because files open on the library page, which had no
 * outputs row. The row is offered for every file on the phone (recordings, links, documents), never for an entry
 * that is only in the account (it has no text file here to write into).
 */
class LibraryOutputsKeyTest {
    @Test fun recordingsAndSourcesHaveOutputs() {
        assertEquals(1000000063L, AppLibraryHost.localId("media:1000000063"))
        assertEquals(9000000001L, AppLibraryHost.localId("source:9000000001"))
    }

    @Test fun accountOnlyEntriesAndBadKeysHaveNone() {
        assertNull(AppLibraryHost.localId("remote:abc-123"))
        assertNull(AppLibraryHost.localId("media:"))
        assertNull(AppLibraryHost.localId("media:x1"))
        assertNull(AppLibraryHost.localId(""))
    }
}
