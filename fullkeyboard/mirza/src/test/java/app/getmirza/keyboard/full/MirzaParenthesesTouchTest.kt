package app.getmirza.keyboard.full

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.ParenRig.Page
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.MirzaTouchAreas
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Spec پ۱۴, the touch road (owner, 6 Dec 2026: alpha99 added thumb drift and learned touch areas). Every other test
 * presses a key by its code; a phone presses a place on the glass. Here each key that types a bracket is touched at its
 * centre and at 25 %, 50 % and 75 % of the way from the centre to each edge, through the real keyboard view
 * (`dispatchTouchEvent`, the key detector, MirzaTouchAreas, MirzaTouchBias, MirzaTouchDrift), with no learned drift and
 * with the largest drift the learner can reach (MirzaTouchDrift.MAX_SHARE of a letter key, in every direction). The
 * character committed must be the one of the key under the finger; a case where it is not is named.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaParenthesesTouchTest {
    private val kb = KeyboardHarness()
    private lateinit var rig: ParenRig

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        MirzaSymbolStore.resetForTests()
        rig = ParenRig(kb, ApplicationProvider.getApplicationContext())
    }

    @After
    fun tearDown() {
        MirzaTouchAreas.sDriftX = 0; MirzaTouchAreas.sDriftY = 0
        rig.restore()
        kb.stop()
        MirzaSymbolStore.resetForTests()
    }

    @Test fun `touch every bracket key at its centre and towards its edges, samsung profile`() = run("samsung-default")
    @Test fun `touch every bracket key at its centre and towards its edges, google profile`() = run("google-default")

    private fun tapAt(x: Int, y: Int): String {
        kb.attachWindow()
        val view = kb.service.inputView as View
        val vx = (x + view.paddingLeft).toFloat()
        val vy = (y + view.paddingTop).toFloat()
        val t = SystemClock.uptimeMillis()
        view.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, vx, vy, 0))
        view.dispatchTouchEvent(MotionEvent.obtain(t, t + 40, MotionEvent.ACTION_UP, vx, vy, 0))
        kb.idle()
        return kb.field.value
    }

    private fun waitForTable() {
        if (MirzaTouchBias.shared.table == null) kb.waitFor("touch table loaded") { MirzaTouchBias.shared.table != null }
    }

    private data class Probe(val dx: Int, val dy: Int, val name: String)

    private fun run(profile: String) {
        val cfg = ParenRig.settingsConfigs().first { it.name == profile }
        rig.apply(cfg, fresh = true)
        kb.tap(kb.voiceView, app.getmirza.qalam.tr("صفحه‌کلید", "Keyboard")) // the first open is voice: show the keys
        kb.attachWindow()
        waitForTable()
        val rows = ArrayList<String>()
        var checks = 0
        // The largest drift the learner can reach: MAX_SHARE of the letter key's size, as `publish` turns it into pixels.
        rig.show("en", Page.LETTERS)
        val letter = rig.keys().first { it.primaryCode == 'q'.code }
        val maxDx = (MirzaTouchDrift.MAX_SHARE * letter.width).toInt()
        val maxDy = (MirzaTouchDrift.MAX_SHARE * letter.height).toInt()
        println("TOUCH $profile letter key ${letter.width}x${letter.height}px, max drift ${maxDx}x${maxDy}px")
        val drifts = listOf(Probe(0, 0, "no drift")) + listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1, -1 to -1, 1 to 1, -1 to 1, 1 to -1)
            .map { (sx, sy) -> Probe(sx * maxDx, sy * maxDy, "max drift ($sx,$sy)") }
        val fields = listOf(
            "text" to EditorInfo().apply { packageName = "org.telegram.messenger"; inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = "پیام" },
            "password" to EditorInfo().apply { packageName = "org.telegram.messenger"; inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD },
        )
        val margins = ArrayList<String>()
        for ((fieldName, info) in fields) for (lang in listOf("fa", "en", "ar")) for (page in listOf(Page.SYMBOLS_1, Page.CODE)) {
            kb.open(info)
            val pageId = rig.show(lang, page)
            val bracketKeys = rig.keys().filter { it.primaryCode == '('.code || it.primaryCode == ')'.code }
            checks += 0
            if (bracketKeys.isEmpty()) { rows += "$profile | $fieldName $lang/$page [$pageId] | no bracket key on the page"; continue }
            for (key in bracketKeys) {
                // Case 14: on Persian and Arabic pages in an ordinary text field the key writes the other character.
                val want = ParenModel.written(key.primaryCode.toChar(), "", lang != "en", fieldName == "text", codePage = page == Page.CODE).toString()
                val cx = Keyboard.Key.getCenterX(key); val cy = Keyboard.Key.getCenterY(key)
                margins += "$profile $fieldName $lang/$page key «$want» ${key.width}x${key.height}px at (${key.x},${key.y}); the 75% point is ${key.width / 2 - (key.width / 2 * 3 / 4)}px (x) / ${key.height / 2 - (key.height / 2 * 3 / 4)}px (y) from the edge"
                // How close to an edge a touch can be before the largest drift toward that edge changes the key (numbers for the report).
                if (fieldName == "text") for ((dirName, ux, uy) in listOf(Triple("left", -1, 0), Triple("right", 1, 0), Triple("up", 0, -1), Triple("down", 0, 1))) {
                    MirzaTouchAreas.sDriftX = ux * maxDx; MirzaTouchAreas.sDriftY = uy * maxDy
                    var flip = -1; var landedOn = ""
                    for (pct in 50..99) {
                        val x = cx + ux * key.width / 2 * pct / 100; val y = cy + uy * key.height / 2 * pct / 100
                        if (kb.service.keys().keyboardId != pageId) rig.show(lang, page)
                        kb.field.appReplace(""); kb.idle()
                        if (tapAt(x, y) != want) { flip = pct; landedOn = MirzaTouchAreas.sLastKeyCode.let { c -> rig.keys().firstOrNull { it.primaryCode == c }?.let { it.label?.toString() ?: it.primaryCode.toString() } } ?: "?"; break }
                    }
                    MirzaTouchAreas.sDriftX = 0; MirzaTouchAreas.sDriftY = 0
                    val edge = if (ux != 0) key.width else key.height
                    println("TOUCHFLIP $profile $lang/$page key «$want» toward $dirName with max drift ${maxDx}x${maxDy}px: first wrong key at ${if (flip < 0) "none up to 99" else "$flip"}% of the way to the edge (${if (flip < 0) "-" else "${edge / 2 - edge / 2 * flip / 100}px from the edge"}), lands on «$landedOn»")
                }
                for (drift in drifts) {
                    MirzaTouchAreas.sDriftX = drift.dx; MirzaTouchAreas.sDriftY = drift.dy
                    for ((dirName, ux, uy) in listOf(Triple("centre", 0, 0), Triple("left", -1, 0), Triple("right", 1, 0), Triple("up", 0, -1), Triple("down", 0, 1))) {
                        for (pct in if (ux == 0 && uy == 0) listOf(0) else listOf(25, 50, 75)) {
                            val x = cx + ux * key.width / 2 * pct / 100
                            val y = cy + uy * key.height / 2 * pct / 100
                            if (rig.isSymbols().not() || kb.service.keys().keyboardId != pageId) { rig.show(lang, page) }
                            kb.field.appReplace(""); kb.idle()
                            val typed = tapAt(x, y)
                            checks++
                            if (typed != want) {
                                val landed = MirzaTouchAreas.sLastKeyCode.let { c -> rig.keys().firstOrNull { it.primaryCode == c }?.let { it.label?.toString() ?: it.primaryCode.toString() } }
                                rows += "$profile | $fieldName $lang/$page [$pageId] key «$want» | $dirName $pct% at ($x,$y) of key ${key.x},${key.y} ${key.width}x${key.height} | ${drift.name} (${drift.dx},${drift.dy})px | expected «$want» actual «$typed» (key under the touch after drift: «$landed»)"
                            }
                        }
                    }
                    MirzaTouchAreas.sDriftX = 0; MirzaTouchAreas.sDriftY = 0
                }
            }
        }
        margins.distinct().forEach { println("TOUCHKEY $it") }
        println("MATRIX touch $profile: $checks checks, ${rows.size} failing")
        rows.forEach { println("FAIL touch | $it") }
        assertTrue("touch $profile: ${rows.size} of $checks touches do not type the key under the finger:\n" + rows.take(40).joinToString("\n"), rows.isEmpty())
    }
}
