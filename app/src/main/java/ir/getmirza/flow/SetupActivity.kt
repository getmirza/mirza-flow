package ir.getmirza.flow

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import java.util.concurrent.Executors

/**
 * Setup activity and in-app dictation playground.
 *
 * Provides a guided 4-step setup (OAuth sign-in, mic permission, keyboard
 * enablement, selection) and an interactive in-app speech-to-text test pad.
 */
class SetupActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private lateinit var prefs: Prefs
    private lateinit var api: MirzaApi
    private var testController: DictationController? = null
    private var testMic: MicRecorder? = null

    // UI elements
    private lateinit var loginStatusBadge: TextView
    private lateinit var loginButton: Button
    private lateinit var micStatusBadge: TextView
    private lateinit var micButton: Button
    private lateinit var imeEnableBadge: TextView
    private lateinit var imeSelectBadge: TextView

    private lateinit var testMicButton: Button
    private lateinit var testStatusText: TextView
    private lateinit var testResultEdit: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        api = MirzaApi(prefs)

        initTestController()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(Color.rgb(245, 247, 250))
            setPadding(dp(16), dp(24), dp(16), dp(32))
        }

        // Header
        val pkgInfo = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
        val versionText = pkgInfo?.versionName ?: "0.1.1"
        root.addView(heading("میرزا فلو (Mirza Flow) v$versionText"))
        root.addView(body("تبدیل سریع گفتار به متن تمیز فارسی؛ قابل استفاده در تمام برنامه‌ها و پیام‌رسان‌ها."))

        // Step 1: Login
        val step1 = cardView()
        step1.addView(stepTitle("۱. حساب کاربری میرزا"))
        step1.addView(body("ورود از طریق درگاه امن USSO میرزا. هزینه رونویسی از اعتبار حساب کسر می‌شود."))
        loginStatusBadge = statusBadge("در حال بررسی…", Color.GRAY)
        step1.addView(loginStatusBadge)
        loginButton = primaryButton("ورود با حساب میرزا") {
            if (api.auth.isSignedIn) {
                api.auth.signOut()
                refresh()
            } else {
                startOAuthLogin()
            }
        }
        step1.addView(loginButton)
        root.addView(step1)

        // Step 2: Microphone
        val step2 = cardView()
        step2.addView(stepTitle("۲. دسترسی به میکروفون"))
        step2.addView(body("برای ضبط و ارسال صدا به موتور تبدیل گفتار، دسترسی میکروفون الزامی است."))
        micStatusBadge = statusBadge("بررسی دسترسی…", Color.GRAY)
        step2.addView(micStatusBadge)
        micButton = secondaryButton("اعطای دسترسی میکروفون") {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }
        step2.addView(micButton)
        root.addView(step2)

        // Step 3 & 4: Keyboard Enable & Select
        val step3 = cardView()
        step3.addView(stepTitle("۳. فعال‌سازی و انتخاب کیبورد"))
        step3.addView(body("کیبورد «دیکته‌ی میرزا» را در تنظیمات گوشی روشن کرده و آن را برگزینید."))
        imeEnableBadge = statusBadge("بررسی وضعیت کیبورد…", Color.GRAY)
        step3.addView(imeEnableBadge)
        step3.addView(secondaryButton("⚙️ رفتن به تنظیمات کیبوردهای گوشی") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        })
        imeSelectBadge = statusBadge("", Color.GRAY)
        step3.addView(imeSelectBadge)
        step3.addView(secondaryButton("⌨️ انتخاب دیکته‌ی میرزا برای تایپ") {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        })
        root.addView(step3)

        // Step 5: Test & Dictation Playground
        val step4 = cardView()
        step4.addView(stepTitle("۴. آزمایش مستقیم تبدیل گفتار به متن"))
        step4.addView(body("همین‌جا صحبت کنید تا صدای شما زنده به متن تبدیل و پاک‌نویس شود:"))

        step4.addView(
            CheckBox(this).apply {
                text = "پاک‌نویس هوشمند با هوش مصنوعی (حذف تپق، نیم‌فاصله‌گذاری و علائم)"
                isChecked = prefs.cleanupEnabled
                setOnCheckedChangeListener { _, checked -> prefs.cleanupEnabled = checked }
            },
        )

        testMicButton = setupTestMicButton()
        step4.addView(testMicButton)

        testStatusText = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.rgb(100, 105, 115))
            setPadding(0, dp(4), 0, dp(4))
        }
        step4.addView(testStatusText)

        testResultEdit = EditText(this).apply {
            hint = "متن صحبت شما اینجا نوشته می‌شود (یا برای آزمایش کیبورد، اینجا ضربه بزنید)…"
            minLines = 3
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = rounded(Color.rgb(238, 241, 246), dp(8), Color.rgb(205, 212, 222), dp(1))
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            isFocusable = true
            isFocusableInTouchMode = true
            setOnClickListener {
                requestFocus()
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
            }
        }
        step4.addView(testResultEdit)
        root.addView(step4)

        setContentView(ScrollView(this).apply { addView(root) })

        handleOAuthIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOAuthIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        testController?.cancel()
        io.shutdownNow()
        super.onDestroy()
    }

    private fun handleOAuthIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "ir.getmirza.flow") {
            handleOAuthCallback(data)
        }
    }

    private fun startOAuthLogin() {
        val uri = api.auth.createAuthorizationUri()
        val customTabs = CustomTabsIntent.Builder()
            .setShowTitle(true)
            .build()

        // Prioritize Chrome so users who are already logged in to Mirza in Chrome stay signed in
        val chromePackages = listOf(
            "com.android.chrome",
            "com.chrome.beta",
            "com.chrome.dev",
            "com.chrome.canary"
        )
        for (pkg in chromePackages) {
            try {
                packageManager.getPackageInfo(pkg, 0)
                customTabs.intent.setPackage(pkg)
                customTabs.launchUrl(this, uri)
                return
            } catch (_: PackageManager.NameNotFoundException) {
                // Chrome not installed under this package, try next
            } catch (_: Exception) {
                // If package binding fails, fall through
            }
        }

        // Fallback: system default Custom Tabs or regular browser
        try {
            customTabs.launchUrl(this, uri)
        } catch (_: Exception) {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        }
    }

    private fun handleOAuthCallback(uri: Uri) {
        val returnedState = uri.getQueryParameter("state")
        val code = uri.getQueryParameter("code")
        val error = uri.getQueryParameter("error")
        val errorDesc = uri.getQueryParameter("error_description")

        if (error != null) {
            toast(errorDesc ?: "ورود با خطا مواجه شد: $error")
            refresh()
            return
        }

        val expectedState = prefs.oauthState
        val verifier = prefs.oauthCodeVerifier
        // One-shot: clear pending PKCE state so a callback cannot be replayed.
        prefs.oauthState = ""
        prefs.oauthCodeVerifier = ""

        if (expectedState.isEmpty() || returnedState != expectedState) {
            toast("خطای اعتبارسنجی نشست ورود (state mismatch)")
            refresh()
            return
        }

        if (code.isNullOrEmpty()) {
            toast("کد ورود دریافت نشد")
            refresh()
            return
        }

        loginStatusBadge.text = "در حال تبادل کد و تأیید نشست…"
        loginStatusBadge.setTextColor(Color.rgb(180, 110, 20))

        io.execute {
            val result = runCatching {
                api.auth.exchangeCode(code, verifier)
                api.ping()
            }
            runOnUiThread {
                result.fold(
                    onSuccess = {
                        toast("ورود با موفقیت انجام شد")
                        refresh()
                    },
                    onFailure = {
                        toast(it.message ?: "خطا در تبادل کد ورود")
                        refresh()
                    },
                )
            }
        }
    }

    private fun initTestController() {
        testController = DictationController(
            ports = object : DictationPorts {
                override fun openSession(listener: RealtimeListener) =
                    api.openRealtime(MicRecorder.SAMPLE_RATE, listener)

                override fun startMic(onFrame: (ByteArray, Int) -> Unit): Boolean {
                    val recorder = MicRecorder(onFrame)
                    testMic = recorder
                    return recorder.start()
                }

                override fun stopMic() {
                    testMic?.stop()
                    testMic = null
                }

                override fun cleanup(raw: String, taskUid: String?, done: (Result<String>) -> Unit) {
                    io.execute { done(runCatching { api.cleanup(raw, taskUid).first }) }
                }

                override fun commit(text: String) {
                    val existing = testResultEdit.text.toString()
                    val next = if (existing.isEmpty() || existing.endsWith(" ") || existing.endsWith("\n")) {
                        existing + text
                    } else {
                        "$existing $text"
                    }
                    testResultEdit.setText(next)
                    testResultEdit.setSelection(testResultEdit.text.length)
                }

                override fun post(block: () -> Unit) {
                    main.post(block)
                }
            },
            cleanupEnabled = { prefs.cleanupEnabled },
            onState = ::renderTestState,
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupTestMicButton(): Button = Button(this).apply {
        text = "🎙  نگه‌دارید و صحبت کنید"
        textSize = 16f
        isAllCaps = false
        setTextColor(Color.WHITE)
        background = rounded(Color.rgb(31, 111, 235), dp(12))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(56),
        ).apply {
            setMargins(0, dp(12), 0, dp(8))
        }

        setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    startTestDictation()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    testController?.release()
                    v.performClick()
                    true
                }
                else -> false
            }
        }
        setOnClickListener {
            if (testController?.state is DictationState.Recording) testController?.release()
        }
    }

    private fun startTestDictation() {
        if (!api.auth.isSignedIn) {
            toast("ابتدا در مرحله ۱ وارد حساب میرزا شوید")
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        testController?.press()
    }

    private fun renderTestState(state: DictationState) {
        val (label, recording) = when (state) {
            DictationState.Idle -> "" to false
            DictationState.Connecting -> "در حال اتصال به سرور میرزا…" to true
            is DictationState.Recording -> state.live.ifEmpty { "در حال گوش دادن به صدای شما…" } to true
            is DictationState.Finishing -> state.live.ifEmpty { "در حال پایان ضبط…" } to false
            DictationState.Cleaning -> "در حال پاک‌نویس و ویرایش با هوش مصنوعی…" to false
            is DictationState.Failed -> state.message to false
        }
        testStatusText.text = label
        testStatusText.setTextColor(
            if (state is DictationState.Failed) Color.rgb(180, 35, 24) else Color.rgb(60, 64, 72),
        )
        testMicButton.background = rounded(
            if (recording) Color.rgb(220, 53, 69) else Color.rgb(31, 111, 235),
            dp(12),
        )
        testMicButton.text = if (recording) "● در حال ضبط… رها کنید" else "🎙  نگه‌دارید و صحبت کنید"
    }

    private fun refresh() {
        val signedIn = api.auth.isSignedIn
        val userName = prefs.userDisplayName
        if (signedIn) {
            val label = if (userName.isNotEmpty()) "✓ وارد شدید ($userName)" else "✓ وارد شدید"
            loginStatusBadge.text = label
            loginStatusBadge.setTextColor(Color.rgb(25, 135, 84))
            loginButton.text = "خروج از حساب"
            loginButton.background = rounded(Color.rgb(220, 53, 69), dp(8))
        } else {
            loginStatusBadge.text = "وارد نشده‌اید"
            loginStatusBadge.setTextColor(Color.rgb(180, 35, 24))
            loginButton.text = "ورود با حساب میرزا"
            loginButton.background = rounded(Color.rgb(31, 111, 235), dp(8))
        }

        val micOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micOk) {
            micStatusBadge.text = "✓ دسترسی میکروفون فعال است"
            micStatusBadge.setTextColor(Color.rgb(25, 135, 84))
            micButton.visibility = View.GONE
        } else {
            micStatusBadge.text = "دسترسی میکروفون داده نشده است"
            micStatusBadge.setTextColor(Color.rgb(180, 35, 24))
            micButton.visibility = View.VISIBLE
        }

        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        val imeEnabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        val currentIme = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            .orEmpty().startsWith("$packageName/")

        if (imeEnabled) {
            imeEnableBadge.text = "✓ کیبورد «دیکته‌ی میرزا» در تنظیمات فعال است"
            imeEnableBadge.setTextColor(Color.rgb(25, 135, 84))
        } else {
            imeEnableBadge.text = "هنوز در تنظیمات فعال نشده (کلید روبروی دیکته میرزا را روشن کنید)"
            imeEnableBadge.setTextColor(Color.rgb(180, 35, 24))
        }

        if (currentIme) {
            imeSelectBadge.text = "✓ کیبورد «دیکته‌ی میرزا» کیبورد فعال گوشی شماست"
            imeSelectBadge.setTextColor(Color.rgb(25, 135, 84))
        } else if (imeEnabled) {
            imeSelectBadge.text = "فعال است؛ با زدن دکمه زیر، «دیکته‌ی میرزا» را انتخاب کنید"
            imeSelectBadge.setTextColor(Color.rgb(180, 110, 20))
        } else {
            imeSelectBadge.text = "پس از فعال‌سازی، آن را برای تایپ برگزینید"
            imeSelectBadge.setTextColor(Color.GRAY)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun heading(text: String) = TextView(this).apply {
        this.text = text
        textSize = 24f
        setTextColor(Color.rgb(28, 30, 34))
        setPadding(0, 0, 0, dp(4))
    }

    private fun stepTitle(text: String) = TextView(this).apply {
        this.text = text
        textSize = 17f
        setTextColor(Color.rgb(28, 30, 34))
        setPadding(0, 0, 0, dp(4))
    }

    private fun body(text: String) = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTextColor(Color.rgb(90, 96, 106))
        setPadding(0, 0, 0, dp(8))
    }

    private fun statusBadge(text: String, color: Int) = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTextColor(color)
        setPadding(0, 0, 0, dp(8))
    }

    private fun cardView() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(Color.WHITE, dp(12), Color.rgb(228, 232, 238), dp(1))
        setPadding(dp(16), dp(16), dp(16), dp(16))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            setMargins(0, dp(12), 0, 0)
        }
    }

    private fun primaryButton(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 15f
        setTextColor(Color.WHITE)
        background = rounded(Color.rgb(31, 111, 235), dp(8))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(48),
        )
        setOnClickListener { onClick() }
    }

    private fun secondaryButton(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 14f
        setTextColor(Color.rgb(31, 111, 235))
        background = rounded(Color.rgb(240, 245, 255), dp(8), Color.rgb(180, 205, 250), dp(1))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(46),
        ).apply {
            setMargins(0, dp(6), 0, 0)
        }
        setOnClickListener { onClick() }
    }

    private fun rounded(color: Int, radiusDp: Int, strokeColor: Int = 0, strokeWidthDp: Int = 0) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeWidthDp > 0) {
                setStroke(dp(strokeWidthDp), strokeColor)
            }
        }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQ_MIC = 1
    }
}
