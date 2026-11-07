package app.getmirza.qalam

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileSpoolTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun closeKeepsTheAudioAndAppendResumes() {
        val f = tmp.newFile("seg-001.pcm")
        val s = FileSpool(f)
        s.append(byteArrayOf(1, 2, 3, 4), 4)
        s.close()
        assertTrue(f.exists())
        assertEquals(4L, f.length())
        FileSpool(f).apply { append(byteArrayOf(5, 6), 2); close() }
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6), f.readBytes())
    }
}
