package app.getmirza.keyboard.full

import android.app.Activity
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.getmirza.keyboard.BuildConfig
import app.getmirza.qalam.Appearance
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.UiStyle.applyType
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr

/** The «تازه‌ها» page: from Settings and from the «میرزا به‌روز شد» chip. */
class MirzaWhatsNewActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Appearance.apply(this)
        title = MirzaWhatsNew.TITLE
        val versions = MirzaWhatsNew.read(this, BuildConfig.VERSION_NAME)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), dp(16), dp(16), dp(24))
            fun text(value: String, heading: Boolean) = addView(TextView(context).apply {
                text = value
                applyType(if (heading) MirzaTokens.Type.subtitle1 else MirzaTokens.Type.subtitle2)
                setTextColor(MirzaTokens.textPrimary)
                textDirection = android.view.View.TEXT_DIRECTION_RTL
                androidx.core.view.ViewCompat.setAccessibilityHeading(this, heading)
                setPadding(0, if (heading) dp(20) else dp(6), 0, 0)
            })
            if (versions.isEmpty()) text(tr("چیزی برای نشان دادن نیست.", "Nothing to show."), false)
            versions.forEach { version ->
                text(tr("نسخه‌ی ${version.label}", "Version ${version.name}"), true)
                version.lines.forEach { text("• $it", false) }
            }
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(MirzaTokens.background)
            isFillViewport = true
            fitsSystemWindows = true
            addView(column)
        })
        event()
    }

    private fun event() = MirzaUpdates.event("full_whats_new_opened", mapOf("from" to (intent.getStringExtra(EXTRA_FROM) ?: "settings")))

    companion object {
        const val EXTRA_FROM = "from"
    }
}
