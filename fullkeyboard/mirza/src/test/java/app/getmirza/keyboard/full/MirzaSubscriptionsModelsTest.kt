package app.getmirza.keyboard.full

import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.getmirza.keyboard.SubscriptionsActivity
import app.getmirza.qalam.DictationSubscription
import app.getmirza.qalam.OfflineModels
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.scrollPage
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import java.io.File
import java.time.OffsetDateTime
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * «اشتراک‌ها» after the owner's alpha70 phone (3 Dec): signed in with no plan the page showed one huge empty card and
 * nothing else in view. "Here I must see my offline models and my options": the status card hugs its words, the plans
 * with prices and «خرید» follow, then «مدل‌های آفلاین» with each model, its state and actions, and the same
 * online/offline switch as the dictation settings.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaSubscriptionsModelsTest {
    private val context get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
    private val prefs get() = Prefs(context)
    private val made = ArrayList<File>()

    @Before fun setUp() {
        // An arm64 phone: offline dictation is supported.
        ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", arrayOf("arm64-v8a"))
        // No real server: a read fails at once and the last known status stays.
        prefs.apiBase = "http://127.0.0.1:9/api"
        OfflineModels.setLanguage(context, "fa")
    }

    @After fun tearDown() {
        prefs.accessToken = ""
        prefs.userId = ""
        prefs.subscriptionCache = ""
        prefs.useOfflineModel = false
        prefs.apiBase = Prefs.DEFAULT_API_BASE
        made.forEach { it.deleteRecursively() }
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup && v.visibility == View.VISIBLE) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun texts(v: View) = views(v).filter { it.visibility == View.VISIBLE }.mapNotNull { (it as? TextView)?.text?.toString() }
    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()

    private fun signIn(sub: DictationSubscription?) {
        prefs.accessToken = "token"
        prefs.userId = "user-1"
        if (sub != null) prefs.subscriptionCache = "user-1\n" + sub.toJson()
    }

    private val none = DictationSubscription(active = false, secondsLeft = 0, expiresAt = null, activeSessions = 0, maxSessions = null)
    private val plan = DictationSubscription(active = true, secondsLeft = 5 * 3600, expiresAt = OffsetDateTime.now().plusDays(20).toString(), activeSessions = 0, maxSessions = 2)

    private fun open(): android.app.Activity {
        val page = Robolectric.buildActivity(SubscriptionsActivity::class.java).setup().get()
        idle()
        val decor = page.window.decorView
        decor.measure(View.MeasureSpec.makeMeasureSpec(411, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(891, View.MeasureSpec.EXACTLY))
        decor.layout(0, 0, 411, 891)
        return page
    }

    private fun cardOf(page: android.app.Activity, label: String): View {
        val t = views(page.window.decorView).first { it is TextView && it.text.toString() == label }
        // The card is the text's first ancestor with the page's column as parent.
        return generateSequence(t) { it.parent as? View }.first { (it.parent as? View)?.parent is android.widget.ScrollView }
    }

    /** Empty room at the card's bottom: between its last visible word or button and its edge (padding aside). */
    private fun emptyBelow(card: View): Int {
        // Words, buttons and bars; a bare spacer view is room, not content.
        val leaves = views(card).filter { it.visibility == View.VISIBLE && it !is ViewGroup && it.height > 0 && it.javaClass != View::class.java }
        val bottom = leaves.maxOf { IntArray(2).also { a -> it.getLocationInWindow(a) }[1] + it.height }
        return topOnScreen(card) + card.height - card.paddingBottom - bottom
    }

    private fun topOnScreen(v: View): Int = IntArray(2).also { v.getLocationInWindow(it) }[1]

    private fun assertSections(page: android.app.Activity) {
        val t = texts(page.window.decorView)
        assertTrue(t.toString(), t.contains("دیکته‌ی آنلاین، ماهانه"))
        assertTrue(t.toString(), t.any { it.contains("هزار تومان") })
        assertTrue(t.toString(), t.contains("خرید"))
        assertTrue(t.toString(), t.contains("مدل‌های آفلاین"))
        assertTrue(t.toString(), t.contains("آنلاین") && t.contains("آفلاین"))
        // Every offered model of the language is listed with its size, also while dictation is online.
        OfflineModels.forLanguage(OfflineModels.language(context)).forEach { m ->
            assertTrue("${m.label()} in $t", t.contains(m.label()))
        }
        assertTrue(t.toString(), t.any { it.contains("مگابایت") })
    }

    @Test fun `signed out - the sign-in first, then the plans, and the offline models with the switch`() {
        val page = open()
        val t = texts(page.window.decorView)
        assertTrue(t.toString(), t.contains("ورود و گرفتن هدیه"))
        assertSections(page)
    }

    @Test fun `no plan - the status card hugs its words and the plans start on the first screen`() {
        signIn(none)
        val page = open()
        val status = cardOf(page, "اشتراک ندارید")
        assertTrue("empty room at the bottom of the status card: ${emptyBelow(status)}px", emptyBelow(status) <= 16)
        assertTrue("plans start on screen", topOnScreen(cardOf(page, "دیکته‌ی آنلاین، ماهانه")) < 891)
        assertSections(page)
    }

    @Test fun `an active plan - its name and time left, and the plans and models still show`() {
        signIn(plan)
        val page = open()
        val t = texts(page.window.decorView)
        assertTrue(t.toString(), t.contains("اشتراک دیکته‌ی آنلاین"))
        // Owner, 3 Dec: a plan shows no amount, only that it is on and until when.
        assertTrue(t.toString(), t.any { it.startsWith("فعال، تا ") })
        assertFalse(t.toString(), t.any { it.contains("ساعت مانده") })
        assertTrue("status card hugs", emptyBelow(cardOf(page, "اشتراک دیکته‌ی آنلاین")) <= 16)
        assertSections(page)
    }

    @Test fun `models absent - each can be downloaded`() {
        val page = open()
        val downloads = views(page.window.decorView).count { it.contentDescription?.toString() == "دانلود" }
        assertTrue("download buttons: $downloads", downloads >= OfflineModels.forLanguage(OfflineModels.language(context)).size)
    }

    @Test fun `a model on the phone - marked downloaded, with delete, and no download for it`() {
        val all = OfflineModels.forLanguage(OfflineModels.language(context))
        val spec = all.last()
        val dir = File(context.filesDir, spec.dir).also { made += it; it.mkdirs() }
        spec.runtime.requiredFiles.forEach { File(dir, it).apply { parentFile?.mkdirs() }.writeText("x") }
        assertTrue("files for ${spec.id} in $dir: ${dir.list()?.toList()}", app.getmirza.qalam.OfflineModel.isReady(context, spec))
        val page = open()
        assertTrue("still there after the page opened: ${dir.list()?.toList()}", app.getmirza.qalam.OfflineModel.isReady(context, spec))
        val t = texts(page.window.decorView)
        assertTrue(t.toString(), t.contains("دانلود شده") || t.contains("انتخاب‌شده") || t.contains("فعال"))
        val downloads = views(page.window.decorView).count { it.contentDescription?.toString() == "دانلود" }
        assertTrue("download buttons: $downloads", downloads == all.size - 1)
        assertFalse(t.toString(), t.contains("این گوشی دیکته‌ی بدون اینترنت را پشتیبانی نمی‌کند؛ دیکته با اینترنت انجام می‌شود."))
    }

    @Test fun `no plan, read just now - the status card on the page has no empty room (the owner's phone, 3 Dec)`() {
        signIn(null)
        val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val card = app.getmirza.keyboard.GiftCard(activity, prefs, app.getmirza.qalam.MirzaApi(prefs), java.util.concurrent.Executor { it.run() },
            onSignIn = {}, onSubscriptionsPage = true, fetch = { none })
        val page = activity.scrollPage { addView(card.view) }
        activity.setContentView(page)
        card.refresh()
        idle()
        page.measure(View.MeasureSpec.makeMeasureSpec(411, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(891, View.MeasureSpec.EXACTLY))
        page.layout(0, 0, 411, 891)
        assertTrue(texts(card.view).toString(), texts(card.view).contains("اشتراک ندارید"))
        val tree = views(card.view).joinToString { "${it.javaClass.simpleName}:${(it as? TextView)?.text ?: ""}:${it.height}:${it.visibility}:${it.layoutParams?.height}" }
        assertTrue("empty room at the bottom of the status card: ${emptyBelow(card.view)}px of ${card.view.height}; $tree", emptyBelow(card.view) <= 16)
    }
}
