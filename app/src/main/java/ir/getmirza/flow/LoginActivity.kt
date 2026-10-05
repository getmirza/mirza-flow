package ir.getmirza.flow

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.webkit.CookieManager
import android.window.OnBackInvokedDispatcher
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Sign in with the user's own Mirza (USSO) account using the real
 * getmirza.ir sign-in page, so OTP, passkey, captcha and Google all work
 * unchanged. When the browser lands back on the dashboard, the session
 * cookies are copied into app-private storage and the WebView cookies are wiped.
 */
class LoginActivity : Activity() {
    private lateinit var web: WebView
    private var done = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        // Start from a clean jar so we never pick up a stale or foreign session.
        cookies.removeAllCookies(null)

        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    // Keep the flow on Mirza hosts; anything else opens nowhere.
                    val host = request.url.host.orEmpty()
                    return !(host == SITE_HOST || host.endsWith(".$SITE_HOST") || host == "accounts.google.com")
                }

                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) = tryCapture(url)

                override fun onPageFinished(view: WebView, url: String) = tryCapture(url)
            }
        }
        cookies.setAcceptThirdPartyCookies(web, false)
        setContentView(web)
        registerBack()
        web.loadUrl(SIGN_IN_URL)
    }

    private fun tryCapture(url: String) {
        if (done || !url.startsWith(DASHBOARD_URL)) return
        val jar = CookieManager.getInstance().getCookie(SITE_URL)
        val access = cookieValue(jar, ACCESS_COOKIE) ?: return
        val refresh = cookieValue(jar, REFRESH_COOKIE) ?: return
        done = true
        MirzaApi(Prefs(this)).auth.save(UssoTokens(access, refresh))
        CookieManager.getInstance().removeAllCookies(null)
        setResult(RESULT_OK)
        finish()
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }

    /** Back steps through the sign-in pages before leaving (API 33+ predictive back). */
    private fun registerBack() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
            if (web.canGoBack()) web.goBack() else finish()
        }
    }

    companion object {
        private const val SITE_HOST = "getmirza.ir"
        private const val SITE_URL = "https://getmirza.ir"
        private const val DASHBOARD_URL = "https://getmirza.ir/dashboard"
        private const val SIGN_IN_URL = "https://getmirza.ir/auth/sign-in/?returnTo=%2Fdashboard%2F"
        private const val ACCESS_COOKIE = "usso-access-token"
        private const val REFRESH_COOKIE = "usso-refresh-token"
    }
}
