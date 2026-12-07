package app.getmirza.qalam

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * Reusable post-first-dictation card offering the offline backup model and showing durable download state.
 * Shared across the onboarding closing screen, home screen, and settings ([OnboardingScreen], [KeyboardActivity],
 * [AccountActivity]). Collapses to [View.GONE] whenever [OfflineFallback.cardLook] returns null.
 */
class OfflineFallbackCard(
    private val activity: Activity,
    private val prefs: Prefs,
    private val api: MirzaApi,
    private val surface: String,
) {
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val view: LinearLayout = activity.card {
        addView(body)
        visibility = View.GONE
    }

    private var lastShownPhase: OfflineFallback.Phase? = null
    private var sawActiveDownload = false
    private var renderedPhase: OfflineFallback.Phase? = null
    private var lastLook: OfflineFallback.CardLook? = null
    private var progressRing: ProgressRing? = null
    private var progressLabel: TextView? = null
    private var progressBar: ProgressBar? = null

    private val onFallbackChanged: (OfflineModelSpec?) -> Unit = { finished ->
        if (!activity.isDestroyed) {
            refresh()
            if (finished != null && sawActiveDownload && !activity.isFinishing) {
                sawActiveDownload = false
                Snack.show(
                    activity,
                    tr("پشتیبان آفلاین آماده است؛ هنگام قطعی اینترنت خودکار فعال می‌شود.", "Offline backup is ready; it turns on automatically when there's no internet."),
                )
            } else if (finished != null) {
                sawActiveDownload = false
            }
        }
    }

    private val onModelDownload = ModelDownloads.Listener {
        if (!activity.isDestroyed) refresh()
    }

    init {
        OfflineFallbackDownloads.listen(onFallbackChanged)
        ModelDownloads.listen(onModelDownload)
    }

    fun refresh() {
        val state = OfflineFallbackDownloads.state(activity, prefs, api)
        when (state.phase) {
            OfflineFallback.Phase.DOWNLOADING,
            OfflineFallback.Phase.QUEUED_WIFI,
            OfflineFallback.Phase.QUEUED_ANY,
            -> sawActiveDownload = true
            OfflineFallback.Phase.OFFER,
            OfflineFallback.Phase.DISMISSED,
            OfflineFallback.Phase.NOT_APPLICABLE,
            OfflineFallback.Phase.FAILED,
            -> sawActiveDownload = false
            OfflineFallback.Phase.READY -> Unit
        }
        val look = OfflineFallback.cardLook(state)
        if (look == null) {
            lastShownPhase = null
            renderedPhase = null
            lastLook = null
            progressRing = null
            progressLabel = null
            progressBar = null
            view.visibility = View.GONE
            body.removeAllViews()
            return
        }
        view.visibility = View.VISIBLE
        if (state.phase != lastShownPhase) {
            lastShownPhase = state.phase
            Monitoring.event(
                "offline_fallback_shown",
                mapOf("surface" to surface, "phase" to state.phase.name.lowercase()),
            )
        }
        draw(state, look)
    }

    fun destroy() {
        OfflineFallbackDownloads.unlisten(onFallbackChanged)
        ModelDownloads.unlisten(onModelDownload)
    }

    private fun draw(state: OfflineFallback.State, look: OfflineFallback.CardLook) {
        if (look == lastLook && state.phase == renderedPhase) return
        if (
            state.phase == OfflineFallback.Phase.DOWNLOADING &&
            renderedPhase == OfflineFallback.Phase.DOWNLOADING &&
            progressBar != null &&
            progressRing != null
        ) {
            val percent = look.progressPercent
            progressRing?.percent = percent?.takeIf { it >= 0 }
            progressLabel?.text = look.progressText.orEmpty()
            progressBar?.apply {
                val p = percent ?: -1
                isIndeterminate = p < 0
                if (p >= 0) progress = p
            }
            lastLook = look
            return
        }

        body.removeAllViews()
        progressRing = null
        progressLabel = null
        progressBar = null
        val accent = if (look.errorTone) MirzaTokens.Accent.error else MirzaTokens.Accent.primary
        view.background = if (look.errorTone) {
            UiStyle.rect(MirzaTokens.paper, activity.dp(MirzaTokens.Radius.CARD), MirzaTokens.error.main, activity.dp(1))
        } else {
            UiStyle.rect(MirzaTokens.paper, activity.dp(MirzaTokens.Radius.CARD))
        }

        body.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(FrameLayout(activity).apply {
                background = UiStyle.rect(MirzaTokens.alpha(accent, MirzaTokens.SOFT_BG), activity.dp(10))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                addView(
                    IconView(activity, if (look.errorTone) Icon.WARNING else Icon.CLOUD_DOWNLOAD, accent).apply { isClickable = false },
                    FrameLayout.LayoutParams(activity.dp(20), activity.dp(20), Gravity.CENTER),
                )
            }, LinearLayout.LayoutParams(activity.dp(36), activity.dp(36)).apply { marginEnd = activity.dp(12) })
            addView(
                activity.text(look.title, MirzaTokens.Type.subtitle1, if (look.errorTone) accent else MirzaTokens.textPrimary).apply {
                    accessibilityLiveRegion = if (state.phase == OfflineFallback.Phase.DOWNLOADING) {
                        View.ACCESSIBILITY_LIVE_REGION_NONE
                    } else {
                        View.ACCESSIBILITY_LIVE_REGION_POLITE
                    }
                },
                LinearLayout.LayoutParams(0, WRAP, 1f),
            )
        })

        if (look.body.isNotBlank()) {
            body.addView(
                activity.text(look.body, MirzaTokens.Type.body2, MirzaTokens.textSecondary),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) },
            )
        }

        val percent = look.progressPercent
        if (percent != null) {
            body.addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    ProgressRing(activity).apply {
                        this.percent = percent.takeIf { it >= 0 }
                        progressRing = this
                    },
                    LinearLayout.LayoutParams(activity.dp(24), activity.dp(24)).apply { marginEnd = activity.dp(8) },
                )
                look.progressText?.let { label ->
                    addView(
                        activity.text(label, MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply {
                            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_NONE
                            progressLabel = this
                        },
                        LinearLayout.LayoutParams(WRAP, WRAP),
                    )
                }
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })

            body.addView(ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                styleMirza()
                isIndeterminate = percent < 0
                if (percent >= 0) progress = percent
                progressBar = this
            }, LinearLayout.LayoutParams(MATCH, activity.dp(8)).apply { topMargin = activity.dp(8) })
        }

        look.primaryLabel?.let { label ->
            val action = look.primaryAction ?: return@let
            body.addView(
                activity.primaryButton(label) { dispatch(state.phase, action) },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) },
            )
        }

        look.linkLabel?.let { label ->
            val action = look.linkAction ?: return@let
            body.addView(
                activity.textButton(label) { dispatch(state.phase, action) }.apply {
                    minHeight = activity.dp(48)
                },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) },
            )
        }

        look.secondaryLabel?.let { label ->
            val action = look.secondaryAction ?: return@let
            body.addView(
                activity.secondaryButton(label) { dispatch(state.phase, action) },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) },
            )
        }

        renderedPhase = state.phase
        lastLook = look
    }

    private fun dispatch(phase: OfflineFallback.Phase, action: OfflineFallback.CardAction) {
        when (action) {
            OfflineFallback.CardAction.DOWNLOAD_NOW -> OfflineFallbackDownloads.startNow(activity, surface)
            OfflineFallback.CardAction.QUEUE_WIFI -> OfflineFallbackDownloads.enqueue(activity, wifiOnly = true, surface = surface)
            OfflineFallback.CardAction.STOP -> OfflineFallbackDownloads.stop(activity)
            OfflineFallback.CardAction.CANCEL_QUEUE -> OfflineFallbackDownloads.cancelQueue(activity)
            OfflineFallback.CardAction.DISMISS -> OfflineFallbackDownloads.dismiss(activity, phase)
        }
    }
}
