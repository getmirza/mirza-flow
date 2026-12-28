package app.getmirza.qalam

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The size used for the upload is the file's own, also right after the recording ends (Android's list is late). */
@RunWith(AndroidJUnit4::class)
class RecordingSizeTest {
    private val library = RecordingLibrary(InstrumentationRegistry.getInstrumentation().targetContext)

    @Test fun sizeRightAfterTheRecordingEnds() {
        val recording = library.create()
        try {
            recording.out.write(ByteArray(HEADER))
            recording.out.fd.sync()
            // Any reader that opens and closes the file makes Android list the size it has at that moment.
            library.durationMs(recording.item)
            recording.out.write(ByteArray(AUDIO))
            recording.close()
            val listed = library.get(recording.item.id)!!
            println("RecordingSizeTest listed=${listed.sizeBytes} real=${HEADER + AUDIO}")
            assertEquals((HEADER + AUDIO).toLong(), library.withSizeOnDisk(listed).sizeBytes)
            // The mechanism itself, whatever the list says on this Android version.
            assertEquals((HEADER + AUDIO).toLong(), library.withSizeOnDisk(listed.copy(sizeBytes = HEADER.toLong())).sizeBytes)
        } finally {
            library.delete(recording.item)
        }
    }

    private companion object {
        const val HEADER = 215
        const val AUDIO = 9_000_000
    }
}
