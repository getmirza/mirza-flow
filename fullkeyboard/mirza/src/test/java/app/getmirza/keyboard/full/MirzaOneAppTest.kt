package app.getmirza.keyboard.full

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Owner, 27 Nov: "move everything (the package name …) to the keyboard; we do not want two keyboard apps any more".
 * The keyboard is installed as an update over the voice keyboard: the same app id, the same signing file, and a
 * higher version code than any voice keyboard build. (Spec ظ۱۰.)
 */
class MirzaOneAppTest {
    private val mirza = File("build.gradle").readText()
    private val voice = File("../../keyboard/build.gradle.kts").readText()

    private fun first(regex: String, text: String) = Regex(regex).find(text)!!.groupValues[1]

    @Test
    fun `the keyboard has the voice keyboard's app id, so it installs over it as one app`() {
        val voiceId = first("""applicationId\s*=\s*"([^"]+)"""", voice)
        assertEquals("app.getmirza.keyboard", voiceId)
        assertEquals(voiceId, first("""applicationId\s+'([^']+)'""", mirza))
    }

    @Test
    fun `the keyboard's version code is above every voice keyboard build`() {
        val voiceCode = first("""versionCode\s*=\s*(\d+)""", voice).toInt()
        val code = first("""versionCode\s+(\d+)""", mirza).toInt()
        assertTrue("keyboard $code must be above the voice keyboard's $voiceCode", code > voiceCode)
    }

    @Test
    fun `both apps are signed from the same signing file`() {
        assertTrue(mirza.contains("/.mirza/signing/qalam.properties"))
        assertTrue(voice.contains("/.mirza/signing/qalam.properties"))
    }
}
