package app.getmirza.qalam

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout

/**
 * «شیوهٔ پردازش»: online (Mirza account) or offline (the on-device engine plus the chosen model, 33-141 MB, downloaded when chosen);
 * delete the engine. Shared by the full app's account page and the keyboard app
 * (docs/APP_SPLIT_PLAN_2026-11.md). Call [refresh] when the page shows, and [destroy] when it closes.
 */
class OfflineCard(private val activity: Activity, private val prefs: Prefs, private val compact: Boolean = false) {
    private val context get() = activity
    private val main = Handler(Looper.getMainLooper())
    private val offlineState = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)
    private val offlineBar = GradientBar(activity).apply { visibility = View.GONE }
    private val offlineActions = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    /** Download and delete, always last, after the line that describes the model. */
    private val offlineButtons = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    /** The online/offline choice in [compact] mode, at the end of the title line. */
    private val modeSlot = LinearLayout(activity)
    @Volatile private var downloading = false

    /**
     * The full card (account page), or with [compact] a plain row without card chrome for a settings list
     * (keyboard app): the title, the online/offline choice, and a line about the engine only when there is
     * something to say (offline chosen, downloading, failed).
     */
    val view: View = if (compact) LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, context.dp(12), 0, context.dp(12))
        // Same shape as the other settings rows: the name on one side, the choice at the other end.
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(context.text(tr("شیوهٔ پردازش", "Processing"), MirzaTokens.Type.body1), LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(modeSlot)
        })
        addView(offlineActions, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
        addView(offlineBar, LinearLayout.LayoutParams(MATCH, context.dp(4)).apply { topMargin = context.dp(8) })
        addView(offlineState, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4) })
        addView(offlineButtons, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
    } else context.card {
        addView(context.cardTitle(tr("شیوهٔ پردازش", "Processing")))
        addView(offlineState)
        addView(offlineBar, LinearLayout.LayoutParams(MATCH, context.dp(4)).apply { topMargin = context.dp(8) })
        addView(offlineActions, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
        addView(offlineButtons, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    fun refresh() = renderOffline()

    /** Stops a download in progress (the page is closing). */
    fun destroy() {
        downloading = false
    }

    /**
     * The processing mode, the same choice as the first run's (owner, 10 Nov): «آنلاین» or «آفلاین». Choosing offline
     * without the engine on the phone starts its download; dictation stays online until the engine is ready.
     */
    private fun renderOffline() {
        offlineActions.removeAllViews(); offlineButtons.removeAllViews()
        modeSlot.removeAllViews()
        if (downloading) return
        offlineState.setTextColor(MirzaTokens.textSecondary)
        offlineState.visibility = View.VISIBLE
        if (!OfflineSetup.isSupported()) {
            offlineState.text = tr("این گوشی از پردازش آفلاین پشتیبانی نمی‌کند. دیکته با حساب میرزا و آنلاین انجام می‌شود.", "This phone doesn't support offline processing. Dictation runs online with your Mirza account.")
            return
        }
        val ready = prefs.isOfflineModelDownloaded()
        val offline = prefs.useOfflineModel
        val model = OfflineModels.current(context)
        val mb = OfflineModels.downloadMb(context, model)
        (if (compact) modeSlot else offlineActions).addView(segmented(context, listOf(tr("آنلاین", "Online"), tr("آفلاین", "Offline")), if (offline) 1 else 0) { i ->
            val chosen = i == 1
            if (chosen == prefs.useOfflineModel) return@segmented
            prefs.useOfflineModel = chosen
            Monitoring.event("processing_mode_changed", mapOf("mode" to if (chosen) "offline" else "online", "engine_ready" to prefs.isOfflineModelDownloaded(), "model" to model.id))
            if (chosen && !prefs.isOfflineModelDownloaded()) startOfflineDownload(model) else renderOffline()
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { bottomMargin = if (compact) 0 else context.dp(8) })
        if (offline) {
            // Spoken language, then that language's model (owner, 16 Nov: a model fine-tuned for each language).
            // The model in use stays until another is fully downloaded.
            val languages = OfflineModels.languages
            offlineActions.addView(context.text(tr("زبان گفتار", "Spoken language"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            offlineActions.addView(segmented(context, languages.map { languageName(it) }, languages.indexOf(model.language)) { i ->
                pickLanguage(languages[i])
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = context.dp(4); bottomMargin = context.dp(8) })
            // The language's models, light to accurate; the old model is listed only while it is the one in use.
            val models = OfflineModels.forLanguage(model.language) + listOfNotNull(model.takeUnless { it.offered })
            offlineActions.addView(context.text(tr("مدل", "Model"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            val ram = totalRamMb()
            models.forEach { offlineActions.addView(modelRow(it, active = it.id == model.id, fits = OfflineModels.fits(it, ram))) }
        }
        offlineState.text = when {
            offline && ready -> tr("روی خود گوشی، بدون اینترنت و بدون حساب؛ متن مرتب نمی‌شود. برای هر زبان یک مدل در حال استفاده است.", "On the phone itself, without internet or an account; the text isn't tidied. One model is in use for each language.")
            offline -> tr("مدل این زبان هنوز روی گوشی نیست. یکی را دانلود کنید؛ تا آماده شود، دیکته آنلاین انجام می‌شود.", "This language's model isn't on the phone yet. Download one; until it is ready, dictation runs online.")
            compact && ready -> ""
            ready -> tr("با حساب میرزا: دقیق‌تر و با متن مرتب. موتور آفلاین هم روی گوشی هست و وقتی اینترنت یا حساب نباشد خودکار به کار می‌رود.", "With your Mirza account: more accurate, with tidy text. The offline engine is on the phone too and is used automatically when there's no internet or account.")
            compact -> ""
            else -> Dates.persianDigits(tr("با حساب میرزا: دقیق‌تر و با متن مرتب. برای آفلاین، مدلی از حدود $mb مگابایت دانلود می‌شود.", "With your Mirza account: more accurate, with tidy text. Offline downloads a model from about $mb MB."))
        }
        offlineState.visibility = if (offlineState.text.isEmpty()) View.GONE else View.VISIBLE
        if (ready) {
            offlineButtons.addView(context.secondaryButton(tr("حذف موتور", "Delete engine"), Icon.TRASH) {
                prefs.useOfflineModel = false
                offlineActions.removeAllViews(); offlineButtons.removeAllViews()
                Thread({
                    OfflineSetup.delete(activity)
                    main.post { if (!activity.isDestroyed) renderOffline() }
                }, "mirza-offline-delete").start()
            })
        }
    }

    /**
     * One model of the spoken language: its name, one line on size and accuracy, and what can be done with it here:
     * download it, use it (it is on the phone), delete it (on the phone, not in use). A model too heavy for this
     * phone's memory says so and offers nothing.
     */
    private fun modelRow(spec: OfflineModelSpec, active: Boolean, fits: Boolean): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, context.dp(8), 0, context.dp(8))
        val onPhone = OfflineModel.isReady(context, spec)
        val state = when {
            active && onPhone -> tr(" (در حال استفاده)", " (in use)")
            onPhone -> tr(" (روی گوشی)", " (on the phone)")
            else -> ""
        }
        addView(context.text(spec.label() + state, MirzaTokens.Type.body1))
        addView(context.text(spec.note(), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        val buttons = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        when {
            !fits && !onPhone -> addView(context.text(tr("برای حافظهٔ این گوشی سنگین است.", "Too heavy for this phone's memory."), MirzaTokens.Type.caption, MirzaTokens.Accent.error))
            active && onPhone -> Unit
            onPhone -> {
                buttons.addView(context.secondaryButton(tr("استفاده", "Use")) { pickModel(spec) })
                buttons.addView(context.textButton(tr("حذف", "Delete")) { deleteModel(spec) }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = context.dp(8) })
            }
            else -> {
                val mb = OfflineModels.downloadMb(context, spec)
                buttons.addView(context.secondaryButton(Dates.persianDigits(tr("دانلود ($mb مگابایت)", "Download ($mb MB)")), Icon.CLOUD_DOWNLOAD) { pickModel(spec, force = true) })
            }
        }
        if (buttons.childCount > 0) addView(buttons, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = context.dp(4) })
    }

    /** The phone's memory in MB, or 0 when Android does not say (then every model is offered). */
    private fun totalRamMb(): Long = runCatching {
        val info = android.app.ActivityManager.MemoryInfo()
        context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(info)
        info.totalMem / (1024 * 1024)
    }.getOrDefault(0L)

    private fun deleteModel(spec: OfflineModelSpec) {
        offlineActions.removeAllViews(); offlineButtons.removeAllViews()
        Thread({
            runCatching { OfflineSetup.deleteModel(activity, spec) }
            main.post { if (!activity.isDestroyed) renderOffline() }
        }, "mirza-offline-delete-model").start()
    }

    /** Names a spoken language in its own script, so a speaker finds it whatever the app's language. */
    private fun languageName(code: String) = when (code) {
        "fa" -> "فارسی"
        "en" -> "English"
        else -> java.util.Locale(code).let { it.getDisplayLanguage(it) }
    }

    /** Switches the spoken language; its model is used at once when on the phone, else downloaded first. */
    private fun pickLanguage(language: String) {
        if (language == OfflineModels.language(context)) return
        val model = OfflineModels.current(context, language)
        Monitoring.event("offline_language_picked", mapOf("language" to language, "model" to model.id, "on_phone" to OfflineModel.isReady(context, model)))
        if (EnginePack.isInstalled(context) && OfflineModel.isReady(context, model)) switchTo(model) else startOfflineDownload(model)
    }

    /**
     * Off the main thread: releasing the loaded model waits for a decode in progress, which can take seconds with a
     * big model on a slow phone.
     */
    private fun switchTo(model: OfflineModelSpec) {
        offlineActions.removeAllViews(); offlineButtons.removeAllViews()
        Thread({
            OfflineSetup.use(activity, model)
            main.post { if (!activity.isDestroyed) renderOffline() }
        }, "mirza-offline-switch").start()
    }

    /**
     * Uses [model] at once when it is on the phone, else downloads it; the current model works until then. [force]
     * downloads the model in use when it is not on the phone yet.
     */
    private fun pickModel(model: OfflineModelSpec, force: Boolean = false) {
        if (!force && model.id == OfflineModels.current(context, model.language).id) return
        Monitoring.event("offline_model_picked", mapOf("model" to model.id, "on_phone" to OfflineModel.isReady(context, model)))
        if (EnginePack.isInstalled(context) && OfflineModel.isReady(context, model)) switchTo(model) else startOfflineDownload(model)
    }

    private fun startOfflineDownload(model: OfflineModelSpec) {
        if (downloading) return
        downloading = true
        val label = model.label()
        offlineBar.visibility = View.VISIBLE
        offlineBar.fraction = null
        offlineState.setTextColor(MirzaTokens.textSecondary)
        offlineState.text = tr("در حال دانلود مدل «$label»…", "Downloading the $label model…")
        offlineActions.removeAllViews(); offlineButtons.removeAllViews()
        Monitoring.event("offline_download_start", mapOf("model" to model.id))
        Thread({
            val error = try {
                OfflineSetup.download(activity, isCancelled = { !downloading }, model = model) { p ->
                    main.post {
                        if (p >= 0f) {
                            offlineBar.fraction = p
                            offlineState.text = Dates.persianDigits(tr("در حال دانلود مدل «$label»… ٪${(p * 100).toInt()}", "Downloading the $label model… ${(p * 100).toInt()}%"))
                        }
                    }
                }
                null
            } catch (e: Exception) {
                Report.problem("offline_download_failed", "model=${model.id}: ${e.message ?: e::class.java.simpleName}", e)
                UserErrors.text(e, tr("دانلود نشد", "Download failed"))
            }
            main.post {
                if (activity.isDestroyed) return@post
                downloading = false
                offlineBar.visibility = View.GONE
                renderOffline()
                if (error != null) { offlineState.text = error; offlineState.setTextColor(MirzaTokens.Accent.error) }
                else Snack.show(activity, tr("مدل «$label» آماده است", "The $label model is ready"))
            }
        }, "mirza-offline-download").start()
    }
}
