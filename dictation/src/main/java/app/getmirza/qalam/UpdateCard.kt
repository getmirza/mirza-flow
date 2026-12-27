package app.getmirza.qalam

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The newer-version card, the same in Mirza Qalam and the keyboard app (owner, 15 Nov: «the update and its buttons
 * must look alike in both apps»). Only while there is a newer version: the offer and «به‌روزرسانی», a progress bar
 * and «لغو دریافت» while it downloads, «نصب» when it is ready, «دوباره» when it failed.
 *
 * It only draws; the app hands it the offer and the download state, and decides what a tap does.
 */
class UpdateCard(
    private val context: Context,
    private val update: () -> Unit,
    private val install: () -> Unit,
    private val cancel: () -> Unit,
    /** What the update keeps, as the app words it (Persian, English, English verb): Mirza Qalam keeps its files. */
    private val kept: Triple<String, String, String> = Triple("اطلاعاتتان", "your data", "is"),
) {
    private val line: TextView = context.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)
    private val bar = android.widget.ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; styleMirza(); visibility = View.GONE }
    private lateinit var button: TextView
    private lateinit var cancelButton: TextView
    private var offer: UpdateCheck.Offer? = null
    private var state = UpdateDownloads.State()

    val view: LinearLayout = context.card(padV = 12) {
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(IconView(context, Icon.CLOUD_DOWNLOAD, MirzaTokens.Accent.info), LinearLayout.LayoutParams(context.dp(24), context.dp(24)).apply { marginEnd = context.dp(8) })
            addView(context.text(tr("نسخه‌ی تازه‌ی ${AppIdentity.displayName.fa} آماده است", "A new version of ${AppIdentity.displayName.en} is ready"), MirzaTokens.Type.subtitle2), LinearLayout.LayoutParams(0, WRAP, 1f))
        })
        addView(line, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4) })
        addView(bar, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
        button = context.primaryButton(tr("به‌روزرسانی", "Update"), Icon.DOWNLOAD) { if (state.phase == UpdateDownloads.Phase.READY) install() else update() }
        addView(button, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(12) })
        cancelButton = context.textButton(tr("لغو دریافت", "Cancel download")) { cancel() }.apply { visibility = View.GONE }
        addView(cancelButton, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = context.dp(4) })
        visibility = View.GONE
    }

    /** The newer version, or null to hide the card. */
    fun showOffer(offer: UpdateCheck.Offer?) {
        this.offer = offer
        render()
    }

    /** The background download's state. */
    fun showProgress(state: UpdateDownloads.State) {
        this.state = state
        render()
    }

    private fun render() {
        val offer = offer
        val state = state.takeIf { it.version == offer?.version } ?: UpdateDownloads.State()
        view.visibility = if (offer == null) View.GONE else View.VISIBLE
        if (offer == null) return
        val percent = state.percent
        val downloading = state.phase == UpdateDownloads.Phase.DOWNLOADING
        bar.visibility = if (downloading) View.VISIBLE else View.GONE
        bar.isIndeterminate = percent == null
        if (percent != null) bar.progress = percent
        cancelButton.visibility = if (downloading) View.VISIBLE else View.GONE
        button.visibility = if (downloading) View.GONE else View.VISIBLE
        button.text = when (state.phase) {
            UpdateDownloads.Phase.READY -> tr("نصب", "Install")
            UpdateDownloads.Phase.FAILED -> tr("دوباره", "Retry")
            else -> tr("به‌روزرسانی", "Update")
        }
        line.text = when (state.phase) {
            UpdateDownloads.Phase.DOWNLOADING -> {
                val shown = percent?.toString().orEmpty()
                if (percent == null) tr("در حال دریافت — می‌توانید به کارتان ادامه دهید.", "Downloading — you can keep using the app.")
                else tr("در حال دریافت · ${Dates.persianDigits(shown)}٪ — می‌توانید به کارتان ادامه دهید.", "Downloading · $shown% — you can keep using the app.")
            }
            UpdateDownloads.Phase.READY -> tr("دریافت تمام شد. «نصب» را بزنید؛ ${kept.first} پاک نمی‌شود.", "The download finished. Tap “Install”; ${kept.second} ${kept.third} not removed.")
            UpdateDownloads.Phase.FAILED -> state.error.orEmpty().ifEmpty { tr("دریافت کامل نشد.", "The download didn't finish.") }
            UpdateDownloads.Phase.IDLE ->
                tr("نسخه‌ی ${Dates.persianDigits(offer.version)}", "Version ${Dates.persianDigits(offer.version)}") +
                    (if (offer.channel == UpdateCheck.BETA) tr(" (آزمایشی)", " (test)") else "") +
                    tr(" · بی‌آنکه چیزی از ${kept.first} پاک شود.", " · none of ${kept.second} ${kept.third} removed.")
        }
    }
}

/**
 * The app's name and version, centred, with «بررسی به‌روزرسانی» under it when [check] is given (the stores update
 * their own apps). The last thing on the settings page of both apps.
 */
fun android.app.Activity.versionBlock(versionName: String, check: ((done: () -> Unit) -> Unit)?): View = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    gravity = Gravity.CENTER_HORIZONTAL
    addView(text(tr("${AppIdentity.displayName.fa}، نسخه‌ی ${Dates.persianDigits(versionName)}", "${AppIdentity.displayName.en}, version $versionName"), MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply {
        gravity = Gravity.CENTER
        setPadding(0, dp(8), 0, 0)
    })
    AppIdentity.tagline?.let { addView(text(tr(it.fa, it.en), MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply { gravity = Gravity.CENTER }) }
    if (check != null) addView(updateCheckRow(check))
    setPadding(0, 0, 0, dp(16))
}
