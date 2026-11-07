package app.getmirza.qalam

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which names are real titles and which are made up by a machine (plan §4.3). Same cases as the bot. */
class FileNamesTest {

    @Test
    fun `names a machine made up are not titles`() {
        listOf(
            "1730392022.ogg",
            "2026-10-31 15.10.m4a",
            "audio_2026-10-31_15-10-22.ogg",
            "voice_2026-10-31.oga",
            "file_23.oga",
            "AUD-20261031-WA0004.opus",
            "PTT-20261031-WA0012.opus",
            "WhatsApp Audio 2026-10-31 at 15.10.22.mpeg",
            "Recording 12.m4a",
            "New Recording 3.m4a",
            "REC20261031151022.mp3",
            "PXL_20261031_120000.mp4",
            "IMG_4471.jpg",
            "Screenshot_20261031-151022.png",
            "document.pdf",
            "3f2b9c1e-7a4d-4e2b-9c1e-7a4d4e2b9c1e.ogg",
            "a3f9b2c4d5e6f708.wav",
            "ضبط 2026-10-31 15.10.ogg",
            "ویس ۱۲.ogg",
            "x.m4a",
            "BQACAgQAAxkBAAIBc2ZkX9.ogg",
            "youtube_dQw4w9WgXcQ.m4a",
            "Screenshot_20261031-151022_Chrome.png",
            "IMG_20261031_Kitchen.jpg",
            "",
        ).forEach { assertFalse(it, FileNames.isMeaningful(it)) }
    }

    @Test
    fun `names a person chose are titles`() {
        listOf(
            "جلسه با تیم فروش.m4a",
            "کلاس آمار - جلسه ۳.ogg",
            "Team sync notes.m4a",
            "ویس جلسهٔ هیئت مدیره.ogg",
            "Interview with Sara 2026.mp3",
            "درگاه. آخرین نسخه.pdf",
            "Oh, oh.m4a",
            "AI talk.ogg",
            "UTI.m4a",
        ).forEach { assertTrue(it, FileNames.isMeaningful(it)) }
    }

    @Test
    fun `a made-up name shows as a readable date until its title arrives`() {
        val zone = ZoneId.of("Asia/Tehran")
        val made = ZonedDateTime.of(2026, 10, 29, 15, 10, 0, 0, zone).toEpochSecond()
        val today = LocalDate.of(2026, 10, 31)
        assertEquals("ویس ۷ آبان، ۱۵:۱۰", FileMeta.title("audio_2026-10-29_15-10-22.ogg", jalali = true, today = today, madeSec = made, zone = zone))
        // A real name stays as it is.
        assertEquals("جلسه با تیم فروش", FileMeta.title("جلسه با تیم فروش.m4a", jalali = true, today = today, madeSec = made, zone = zone))
    }

    @Test
    fun `the waiting flag of a text job survives a restart`() {
        val job = TextJob(mediaUrl = "u", queued = true)
        assertEquals(job, TextJob.fromJson(job.toJson()))
        assertFalse(TextJob.fromJson(TextJob().toJson()).queued)
    }
}
