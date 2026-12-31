package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

class MirzaWhatsNewTest {
    private val log = """
        ## نسخه‌ی ۱.۲.۱۷ (v1.2.17)
        - هنوز نیامده.
        ## نسخه‌ی ۱.۲.۱۶ (v1.2.16)
        - **کلیپ‌بورد** یکی شد.
        - **فایل بیلد:** `mirza-keyboard-1.2.16.apk`
        ## نسخه‌ی ۱.۱.۱ (v1.1.1)
        - قدیمی.
    """.trimIndent()

    @Test fun `shows the installed version and older ones from 1_2, without the build file`() {
        val versions = MirzaWhatsNew.parse(log, "1.2.16-alpha6")
        assertEquals(listOf("1.2.16"), versions.map { it.name })
        assertEquals("۱.۲.۱۶", versions.single().label)
        assertEquals(listOf("کلیپ‌بورد یکی شد."), versions.single().lines)
    }

    @Test fun `the packed changelog has an entry for the running version`() {
        val versions = MirzaWhatsNew.parse(File("../../keyboard/CHANGELOG.md").readText(), "99.0.0")
        val gradle = File("build.gradle").readText()
        val running = Regex("""versionName\s+["']([0-9.]+)""").find(gradle)!!.groupValues[1]
        assertEquals(running, versions.first().name)
        assertFalse(versions.any { v -> v.lines.any { "فایل بیلد" in it } })
    }
}
