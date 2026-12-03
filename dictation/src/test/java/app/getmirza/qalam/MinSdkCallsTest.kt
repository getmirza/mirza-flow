package app.getmirza.qalam

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Review of alpha73: the apps start at Android 8 (API 26), and `isAccessibilityHeading =` is an Android 9 (API 28)
 * call that crashes there. ViewCompat.setAccessibilityHeading works on every version. Cheap guard over the sources.
 */
class MinSdkCallsTest {
    @Test fun `no API-28 accessibility-heading setter in the apps' code`() {
        val roots = listOf("src/main/java", "../keyboard/src/main/java", "../app/src/main/java", "../fullkeyboard/mirza/src/main/java").map(::File)
        val hits = roots.filter { it.isDirectory }.flatMap { root ->
            root.walkTopDown().filter { it.extension == "kt" }.flatMap { f ->
                f.readLines().mapIndexedNotNull { i, l -> if (Regex("""\bisAccessibilityHeading\s*=""").containsMatchIn(l)) "${f.name}:${i + 1}" else null }
            }
        }
        assertTrue("use ViewCompat.setAccessibilityHeading: $hits", hits.isEmpty())
    }
}
