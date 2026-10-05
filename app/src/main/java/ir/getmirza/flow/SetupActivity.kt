package ir.getmirza.flow

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

/** One-screen setup: API key, mic permission, enable and pick the keyboard, try it. */
class SetupActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var api: MirzaApi
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var keyStatus: TextView
    private lateinit var signInButton: Button
    private lateinit var micStatus: TextView
    private lateinit var imeStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        api = MirzaApi(prefs)

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(28), dp(20), dp(28))
        }

        column.addView(heading("میرزا فلو"))
        column.addView(body("حرف بزنید، متن تمیز فارسی تحویل بگیرید؛ در هر اپی که تایپ می‌کنید."))

        // 1. Sign in with the user's Mirza account (USSO)
        column.addView(step("۱. ورود به حساب میرزا"))
        column.addView(body("با همان حسابی که در getmirza.ir دارید وارد شوید. هزینه از اعتبار همین حساب کم می‌شود."))
        keyStatus = body("")
        column.addView(keyStatus)
        signInButton = Button(this).apply {
            isAllCaps = false
            setOnClickListener {
                if (api.auth.isSignedIn) {
                    api.auth.signOut()
                    refresh()
                } else {
                    startActivityForResult(Intent(this@SetupActivity, LoginActivity::class.java), REQ_LOGIN)
                }
            }
        }
        column.addView(signInButton)

        // 2. Microphone
        column.addView(step("۲. اجازه‌ی میکروفون"))
        micStatus = body("")
        column.addView(micStatus)
        column.addView(
            Button(this).apply {
                text = "دادن اجازه‌ی میکروفون"
                isAllCaps = false
                setOnClickListener { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC) }
            },
        )

        // 3. Enable + select keyboard
        column.addView(step("۳. فعال‌سازی کیبورد"))
        imeStatus = body("")
        column.addView(imeStatus)
        column.addView(
            Button(this).apply {
                text = "فعال کردن «دیکته‌ی میرزا» در تنظیمات"
                isAllCaps = false
                setOnClickListener { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
            },
        )
        column.addView(
            Button(this).apply {
                text = "انتخاب کیبورد"
                isAllCaps = false
                setOnClickListener {
                    (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
                }
            },
        )

        // 4. Options + try
        column.addView(step("۴. امتحان کنید"))
        column.addView(
            CheckBox(this).apply {
                text = "پاک‌نویس خودکار (حذف مکث‌ها، علامت‌گذاری، نیم‌فاصله)"
                isChecked = prefs.cleanupEnabled
                setOnCheckedChangeListener { _, checked -> prefs.cleanupEnabled = checked }
            },
        )
        column.addView(
            EditText(this).apply {
                hint = "این‌جا بزنید، دکمه‌ی میکروفون را نگه دارید و حرف بزنید"
                minLines = 3
                textDirection = View.TEXT_DIRECTION_ANY_RTL
            },
        )
        column.addView(
            body("نکته: صدای شما برای رونویسی به سرور میرزا فرستاده و طبق دقیقه محاسبه می‌شود."),
        )

        setContentView(ScrollView(this).apply { addView(column) })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_LOGIN && resultCode == RESULT_OK) checkSession()
    }

    @Deprecated("Activity API")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    private fun refresh() {
        val micOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        micStatus.text = if (micOk) "✓ اجازه داده شد" else "هنوز اجازه داده نشده"
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        val enabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            .orEmpty().startsWith("$packageName/")
        imeStatus.text = when {
            current -> "✓ کیبورد فعلی است"
            enabled -> "فعال است؛ با «انتخاب کیبورد» آن را برگزینید"
            else -> "هنوز فعال نشده"
        }
        val signedIn = api.auth.isSignedIn
        signInButton.text = if (signedIn) "خروج از حساب" else "ورود با حساب میرزا"
        if (!signedIn) {
            keyStatus.text = "وارد نشده‌اید"
            keyStatus.setTextColor(Color.DKGRAY)
        }
    }

    /** Confirms the new session against ai-toolkit (also exercises token refresh). */
    private fun checkSession() {
        refresh()
        keyStatus.text = "در حال بررسی…"
        keyStatus.setTextColor(Color.DKGRAY)
        io.execute {
            val result = runCatching { api.ping() }
            runOnUiThread {
                result.fold(
                    onSuccess = {
                        keyStatus.text = "✓ وارد شدید"
                        keyStatus.setTextColor(Color.rgb(25, 135, 84))
                    },
                    onFailure = {
                        keyStatus.text = it.message ?: "ورود تأیید نشد"
                        keyStatus.setTextColor(Color.rgb(180, 35, 24))
                    },
                )
                refresh()
            }
        }
    }

    private fun heading(text: String) = TextView(this).apply {
        this.text = text
        textSize = 26f
        setTextColor(Color.rgb(28, 30, 34))
    }

    private fun step(text: String) = TextView(this).apply {
        this.text = text
        textSize = 18f
        setTextColor(Color.rgb(28, 30, 34))
        setPadding(0, dp(22), 0, dp(4))
    }

    private fun body(text: String) = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTextColor(Color.rgb(80, 86, 96))
        setPadding(0, dp(2), 0, dp(4))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQ_MIC = 1
        private const val REQ_LOGIN = 2
    }
}
