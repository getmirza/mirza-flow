package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Contract gate 3 (field kinds), the send result per HTTP status, and the saved queue's purge. */
class QualityGateTest {
    @Test fun knownFieldClassesCountAndTheRestDoNot() {
        for (cls in listOf(1, 2, 3, 4)) assertTrue("class $cls", QualityFieldGate.countsAllowed(cls))
        assertFalse("missing EditorInfo", QualityFieldGate.countsAllowed(null))
        assertFalse("TYPE_NULL (a terminal with raw keys)", QualityFieldGate.countsAllowed(0))
        assertFalse("unknown class 5", QualityFieldGate.countsAllowed(5))
        assertFalse("unknown class 15", QualityFieldGate.countsAllowed(15))
    }

    @Test fun batchIsDroppedOnlyWhenTheServerRefusesItForGood() {
        for (code in listOf(200, 204)) assertTrue("$code taken", qualityBatchFinished(code))
        for (code in listOf(400, 413, 422)) assertTrue("$code refused for good: dropped", qualityBatchFinished(code))
        for (code in listOf(401, 403, 404, 429, 500, 503)) assertFalse("$code retried", qualityBatchFinished(code))
    }

    @Test fun aWholeWordDeleteCountsClustersNotUtf16Units() {
        // ZWNJ joins a Persian letter to the one before it; a ZWJ family emoji is one cluster; 7 clusters, not 9 units.
        val word = "می\u200cخواهم"
        assertEquals(7, QualityAccumulator.clusterCount(word))
        assertEquals(1, QualityAccumulator.clusterCount("👨\u200d👩\u200d👧"))
    }

    @Test fun flagOffPurgeDeletesASavedQueue() {
        val dir = Files.createTempDirectory("quality-purge").toFile()
        val file = File(dir, "quality-outbox.json")
        FileQualityStore(file).write("[\"{}\"]")
        assertTrue(file.exists())
        FileQualityStore(file).delete()
        assertFalse(file.exists())
        dir.deleteRecursively()
    }
}
