package app.getmirza.keyboard.full

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSigningInfo

/** Owner, 26 Dec 2026: keep the sign-in and the three details typed again and again; warn before a password. */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, shadows = [ShadowTestWordList::class])
class MirzaVaultTest {
    private val kb = KeyboardHarness()
    private var unlocks = true
    private val context get() = RuntimeEnvironment.getApplication()
    private val password = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    private val mail = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS

    @Before fun setUp() {
        shadowOf(context).grantPermissions("app.getmirza.keyboard.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        MirzaVault.seal = object : MirzaVault.Seal {
            override fun seal(plain: ByteArray) = plain.reversedArray()
            override fun open(sealed: ByteArray) = sealed.reversedArray()
        }
        MirzaVault.onKept = {}
        MirzaUnlock.ask = { _, done -> done(unlocks) }
        MirzaVault.clear(context)
        context.getSharedPreferences("mirza_vault_backup", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        MirzaVaultBackup.remote = { null }
        kb.start()
    }
    @After fun tearDown() = kb.stop()

    private fun install(app: String, installer: String, certificate: String) {
        val pm = shadowOf(context.packageManager)
        val signing = Shadow.newInstanceOf(SigningInfo::class.java)
        Shadow.extract<ShadowSigningInfo>(signing).setSignatures(arrayOf(Signature(certificate)))
        pm.installPackage(PackageInfo().apply {
            packageName = app
            signingInfo = signing
            applicationInfo = ApplicationInfo().also { it.packageName = app }
        })
        pm.setInstallSourceInfo(app, installer, installer)
    }

    private fun settle() = repeat(20) { kb.idle(100); Thread.sleep(10) }

    private fun open(app: String, type: Int, label: String? = null) {
        val info = EditorInfo().apply { packageName = app; inputType = type; label?.let { hintText = it } }
        kb.field.appReplace("")
        kb.im.restartInput(kb.field, info)
        kb.idle()
        kb.service.onStartInputView(info, false)
        settle()
    }

    private fun write(text: String) {
        kb.field.appReplace(text)
        kb.service.onUpdateSelection(0, 0, text.length, text.length, -1, -1)
        settle()
    }

    private val offers get() = kb.service.vaultOffers!!.shown

    @Test
    fun `an email, a mobile and a national code are told from other text`() {
        assertEquals(MirzaVault.Kind.EMAIL, MirzaVault.kindOf("ali@example.com"))
        assertEquals(MirzaVault.Kind.MOBILE, MirzaVault.kindOf("۰۹۱۲۳۴۵۶۷۸۹"))
        assertEquals(MirzaVault.Kind.NATIONAL, MirzaVault.kindOf("0012345679"))
        assertNull(MirzaVault.kindOf("0012345678"))
        assertNull(MirzaVault.kindOf("1111111111"))
        assertNull(MirzaVault.kindOf("write to ali@example.com today"))
    }

    @Test
    fun `signed out, keeping a password says how to make it survive a new phone`() {
        install("com.example.shop", "com.farsitel.bazaar", "aa11")
        open("com.example.shop", password)
        write("s3cret-pass")
        kb.service.vaultOffers!!.tap(0)
        settle()
        assertEquals(1, offers.size)
        assertTrue(offers[0].contains("حساب") || offers[0].contains("Sign in"))
    }

    @Test
    fun `after the lock screen the password goes in even before the keyboard is drawn again`() {
        install("com.example.shop", "com.farsitel.bazaar", "aa11")
        open("com.example.shop", password)
        write("s3cret-pass")
        kb.service.vaultOffers!!.tap(0)
        settle()
        open("com.example.shop", password)
        var answer: ((Boolean) -> Unit)? = null
        MirzaUnlock.ask = { _, done -> answer = done }
        kb.service.vaultOffers!!.tap(0)
        kb.service.onFinishInputView(true) // the lock's screen covers the app
        answer!!(true)
        kb.service.onFinishInputView(true)
        val back = EditorInfo().apply { packageName = "com.example.shop"; inputType = password }
        kb.im.restartInput(kb.field, back)
        kb.service.onStartInput(back, false)
        settle()
        assertEquals("s3cret-pass", kb.field.value)
    }

    @Test
    fun `an email is kept only after a tap, then offered in an empty email field`() {
        install("com.example.shop", "com.farsitel.bazaar", "aa11")
        open("com.example.shop", mail)
        write("ali@example.com")
        assertEquals(emptyList<String>(), MirzaVault.values(context, MirzaVault.Kind.EMAIL))
        kb.service.vaultOffers!!.tap(0)
        settle()
        assertEquals(listOf("ali@example.com"), MirzaVault.values(context, MirzaVault.Kind.EMAIL))
        open("com.example.shop", mail)
        assertEquals(listOf("ali@example.com"), offers)
        kb.service.vaultOffers!!.tap(0)
        kb.idle()
        assertEquals("ali@example.com", kb.field.value)
    }

    @Test
    fun `a password is kept with its app and filled only for the same signature`() {
        install("com.example.shop", "com.farsitel.bazaar", "aa11")
        open("com.example.shop", password)
        write("s3cret-pass")
        kb.service.vaultOffers!!.tap(0)
        settle()
        assertEquals("s3cret-pass", MirzaVault.login(context, "com.example.shop")!!.password)
        unlocks = false
        open("com.example.shop", password)
        kb.service.vaultOffers!!.tap(0)
        settle()
        assertEquals("a refused lock fills nothing", "", kb.field.value)
        unlocks = true
        open("com.example.shop", password)
        kb.service.vaultOffers!!.tap(0)
        settle()
        assertEquals("s3cret-pass", kb.field.value)
        install("com.example.shop", "com.farsitel.bazaar", "bb22")
        assertNull(MirzaVault.login(context, "com.example.shop"))
    }

    @Test
    fun `a browser gets no password offer, and a warning before the password`() {
        open("com.android.chrome", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
        assertEquals(MirzaCardGuard.message(MirzaCardGuard.Reason.BROWSER_PASSWORD), kb.service.cardWarning)
        write("s3cret-pass")
        assertEquals(emptyList<String>(), offers)
    }

    @Test
    fun `the name written before a password is kept with it`() {
        install("com.example.shop", "com.farsitel.bazaar", "aa11")
        open("com.example.shop", InputType.TYPE_CLASS_TEXT, "نام کاربری")
        write("ali_k")
        open("com.example.shop", password)
        write("s3cret-pass")
        kb.service.vaultOffers!!.tap(0)
        settle()
        assertEquals("ali_k", MirzaVault.login(context, "com.example.shop")!!.user)
    }

    @Test
    fun `the offer to keep a password follows to the screen after the sign-in, and to no other app`() {
        install("com.example.shop", "com.farsitel.bazaar", "aa11")
        open("com.example.shop", password)
        write("s3cret-pass")
        open("com.example.other", InputType.TYPE_CLASS_TEXT)
        assertEquals(emptyList<String>(), offers)
        open("com.example.shop", InputType.TYPE_CLASS_TEXT)
        assertEquals(1, offers.size)
        assertNull("nothing is kept without the tap", MirzaVault.login(context, "com.example.shop"))
        kb.service.vaultOffers!!.tap(0)
        settle()
        assertEquals("s3cret-pass", MirzaVault.login(context, "com.example.shop")!!.password)
    }

    @Test
    fun `what is offered later is the whole password, never a cut-off or a shown one`() {
        install("com.example.shop", "com.farsitel.bazaar", "aa11")
        open("com.example.shop", password)
        write("MyPass12")
        // The last letters and «sign in», faster than the typing pause.
        kb.field.appReplace("MyPass123!")
        kb.service.onUpdateSelection(0, 0, 10, 10, -1, -1)
        open("com.example.shop", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        assertEquals(emptyList<String>(), offers)
        open("com.example.shop", InputType.TYPE_CLASS_TEXT)
        kb.service.vaultOffers!!.tap(0)
        settle()
        assertEquals("MyPass123!", MirzaVault.login(context, "com.example.shop")!!.password)
        open("com.example.shop", password)
        write("abcdef")
        write("ab")
        open("com.example.shop", InputType.TYPE_CLASS_TEXT)
        assertEquals("a password taken back is not offered", emptyList<String>(), offers)
    }

    @Test
    fun `a password corrected while shown is not offered in its old form`() {
        install("com.example.shop", "com.farsitel.bazaar", "aa11")
        open("com.example.shop", password)
        write("MyPass12")
        open("com.example.shop", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        write("MyPass123!")
        open("com.example.shop", InputType.TYPE_CLASS_TEXT)
        assertEquals(emptyList<String>(), offers)
    }

    @Test
    fun `no password is kept or filled in a web page or a visible field`() {
        install("com.example.shop", "com.farsitel.bazaar", "aa11")
        MirzaVault.keepLogin(context, "com.example.shop", "ali", "s3cret-pass")
        for (type in listOf(InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)) {
            open("com.example.shop", InputType.TYPE_CLASS_TEXT or type)
            assertEquals(emptyList<String>(), offers)
            write("another-secret")
            assertEquals(emptyList<String>(), offers)
        }
    }

    @Test
    fun `a restart into the password field of the same app is a new field`() {
        open("com.android.chrome", mail)
        val next = EditorInfo().apply { packageName = "com.android.chrome"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD }
        kb.service.onStartInputView(next, true)
        settle()
        assertEquals(MirzaCardGuard.message(MirzaCardGuard.Reason.BROWSER_PASSWORD), kb.service.cardWarning)
    }

    @Test
    fun `a password field of an app no store installed warns before a key`() {
        install("com.example.sana", "com.google.android.packageinstaller", "cc33")
        open("com.example.sana", password)
        assertEquals(MirzaCardGuard.message(MirzaCardGuard.Reason.OUTSIDE_STORE), kb.service.cardWarning)
    }
}
