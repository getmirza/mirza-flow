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
    private val offlineActions = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    /** Download and delete, always last, after the line that describes the model. */
    private val offlineButtons = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    /** The online/offline choice in [compact] mode, at the end of the title line. */
    private val modeSlot = LinearLayout(activity)
    /** Draws the card again when the download moves on; says so when a model became ready. */
    private val onDownload = ModelDownloads.Listener { finished ->
        if (activity.isDestroyed) return@Listener
        renderOffline()
        finished?.let { m ->
            val used = OfflineModels.current(context, m.language).id == m.id
            Snack.show(activity, if (used) tr("مدل «${m.label()}» آماده است و در حال استفاده است", "The ${m.label()} model is ready and in use")
            else tr("مدل «${m.label()}» آماده است؛ برای استفاده «استفاده» را بزنید", "The ${m.label()} model is ready; tap Use to use it"))
        }
    }

    init { ModelDownloads.listen(onDownload) }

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
        addView(offlineState, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4) })
        addView(offlineButtons, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
    } else context.card {
        addView(context.cardTitle(tr("شیوهٔ پردازش", "Processing")))
        addView(offlineState)
        addView(offlineActions, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
        addView(offlineButtons, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    fun refresh() = renderOffline()

    /** The page is closing; a download in progress goes on and is shown again when the page opens. */
    fun destroy() {
        ModelDownloads.unlisten(onDownload)
    }

    /**
     * The processing mode, the same choice as the first run's (owner, 10 Nov): «آنلاین» or «آفلاین». Offline shows two
     * choices (owner, 17 Nov): the spoken language, then the quality of that language's model, each model with its
     * own state (in use, on the phone, half downloaded, not downloaded). Nothing downloads by itself: the user asks
     * for a model, and can still choose among the others while it comes. Until a model of the language is on the
     * phone, dictation stays online.
     */
    private fun renderOffline() {
        offlineActions.removeAllViews(); offlineButtons.removeAllViews()
        modeSlot.removeAllViews()
        offlineState.setTextColor(MirzaTokens.textSecondary)
        offlineState.visibility = View.VISIBLE
        if (!OfflineSetup.isSupported()) {
            offlineState.text = tr("این گوشی از پردازش آفلاین پشتیبانی نمی‌کند. دیکته با حساب میرزا و آنلاین انجام می‌شود.", "This phone doesn't support offline processing. Dictation runs online with your Mirza account.")
            return
        }
        val ready = prefs.isOfflineModelDownloaded()
        val offline = prefs.useOfflineModel
        val model = OfflineModels.current(context)
        val busy = ModelDownloads.state
        (if (compact) modeSlot else offlineActions).addView(segmented(context, listOf(tr("آنلاین", "Online"), tr("آفلاین", "Offline")), if (offline) 1 else 0) { i ->
            val chosen = i == 1
            if (chosen == prefs.useOfflineModel) return@segmented
            prefs.useOfflineModel = chosen
            Monitoring.event("processing_mode_changed", mapOf("mode" to if (chosen) "offline" else "online", "engine_ready" to prefs.isOfflineModelDownloaded(), "model" to model.id))
            renderOffline()
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { bottomMargin = if (compact) 0 else context.dp(8) })
        if (offline) {
            // 1. The spoken language.
            val languages = OfflineModels.languages
            offlineActions.addView(context.text(tr("۱. زبان گفتار", "1. Spoken language"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            offlineActions.addView(segmented(context, languages.map { languageName(it) }, languages.indexOf(model.language)) { i ->
                pickLanguage(languages[i])
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = context.dp(4); bottomMargin = context.dp(8) })
            // 2. That language's model, light to accurate; the old model is listed only while it is the one in use.
            val models = OfflineModels.forLanguage(model.language) + listOfNotNull(model.takeUnless { it.offered })
            offlineActions.addView(context.text(tr("۲. کیفیت مدل", "2. Model quality"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            val ram = totalRamMb()
            models.forEach { offlineActions.addView(modelRow(it, active = it.id == model.id, fits = OfflineModels.fits(it, ram), busy = busy)) }
        }
        offlineState.text = when {
            offline && ready -> tr("روی خود گوشی، بدون اینترنت و بدون حساب؛ متن مرتب نمی‌شود. برای هر زبان یک مدل در حال استفاده است.", "On the phone itself, without internet or an account; the text isn't tidied. One model is in use for each language.")
            offline -> tr("هنوز مدلی برای این زبان روی گوشی نیست. یکی را دانلود کنید؛ تا آماده شود، دیکته آنلاین انجام می‌شود.", "No model for this language is on the phone yet. Download one; until it is ready, dictation runs online.")
            compact -> ""
            ready -> tr("با حساب میرزا: دقیق‌تر و با متن مرتب. موتور آفلاین هم روی گوشی هست و وقتی اینترنت یا حساب نباشد خودکار به کار می‌رود.", "With your Mirza account: more accurate, with tidy text. The offline engine is on the phone too and is used automatically when there's no internet or account.")
            else -> tr("با حساب میرزا: دقیق‌تر و با متن مرتب. برای کار بدون اینترنت «آفلاین» را بزنید و مدلی را دانلود کنید.", "With your Mirza account: more accurate, with tidy text. For working without internet, choose Offline and download a model.")
        }
        offlineState.visibility = if (offlineState.text.isEmpty()) View.GONE else View.VISIBLE
        if (ready && busy == null) {
            offlineButtons.addView(context.secondaryButton(tr("حذف موتور و همهٔ مدل‌ها", "Delete the engine and all models"), Icon.TRASH) {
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
     * One model of the spoken language: its name and state, one line on size and accuracy, and what can be done
     * with it: use it or delete it (on the phone), stop its download (coming now), continue or start its download.
     * A model too heavy for this phone's memory says so and offers no download.
     */
    private fun modelRow(spec: OfflineModelSpec, active: Boolean, fits: Boolean, busy: ModelDownloads.State?): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, context.dp(8), 0, context.dp(8))
        val onPhone = OfflineModel.isReady(context, spec)
        val coming = busy?.modelId == spec.id
        val totalMb = mb(spec.downloadBytes)
        val keptMb = if (onPhone || coming) 0 else mb(OfflineModel.bytesOnPhone(context, spec))
        val state = when {
            active && onPhone -> tr("در حال استفاده", "In use")
            onPhone -> tr("روی گوشی", "On the phone")
            coming -> tr("در حال دانلود", "Downloading")
            keptMb > 0 -> tr("نیمه‌کاره", "Partly downloaded")
            else -> tr("دانلود نشده", "Not downloaded")
        }
        addView(context.text(spec.label() + " · " + state, MirzaTokens.Type.body1, if (active && onPhone) MirzaTokens.Accent.primary else MirzaTokens.textPrimary))
        addView(context.text(spec.note(), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        ModelDownloads.errors[spec.id]?.let { addView(context.text(it, MirzaTokens.Type.caption, MirzaTokens.Accent.error)) }
        val buttons = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        fun gap() = LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = context.dp(8) }
        when {
            coming -> {
                val f = busy!!.fraction
                addView(GradientBar(activity).apply { fraction = f }, LinearLayout.LayoutParams(MATCH, context.dp(4)).apply { topMargin = context.dp(6) })
                addView(context.text(Dates.persianDigits(
                    if (f == null) tr("در حال آماده شدن…", "Getting ready…")
                    else tr("٪${(f * 100).toInt()} از $totalMb مگابایت", "${(f * 100).toInt()}% of $totalMb MB"),
                ), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
                buttons.addView(context.textButton(tr("توقف", "Stop")) { ModelDownloads.stop() })
            }
            active && onPhone -> Unit
            onPhone -> {
                buttons.addView(context.secondaryButton(tr("استفاده", "Use")) { pickModel(spec) })
                buttons.addView(context.textButton(tr("حذف", "Delete")) { deleteModel(spec) }, gap())
            }
            !fits -> addView(context.text(tr("برای حافظهٔ این گوشی سنگین است.", "Too heavy for this phone's memory."), MirzaTokens.Type.caption, MirzaTokens.Accent.error))
            else -> {
                val label = if (keptMb > 0) tr("ادامهٔ دانلود ($keptMb از $totalMb مگابایت)", "Continue download ($keptMb of $totalMb MB)")
                else tr("دانلود ($totalMb مگابایت)", "Download ($totalMb MB)")
                buttons.addView(context.secondaryButton(Dates.persianDigits(label), Icon.CLOUD_DOWNLOAD) { download(spec) }.apply {
                    // One download at a time; this one waits until the other ends.
                    isEnabled = busy == null
                    alpha = if (busy == null) 1f else 0.4f
                })
                if (keptMb > 0) buttons.addView(context.textButton(tr("حذف", "Delete")) { deleteModel(spec) }, gap())
            }
        }
        if (buttons.childCount > 0) addView(buttons, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = context.dp(4) })
        if (busy != null && !coming && !onPhone && fits) {
            addView(context.text(tr("پس از پایان دانلود فعلی می‌توانید این را دانلود کنید.", "You can download this after the current download ends."), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        }
    }

    private fun mb(bytes: Long) = ((bytes + 500_000) / 1_000_000).toInt()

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
            ModelDownloads.errors.remove(spec.id)
            main.post { if (!activity.isDestroyed) renderOffline() }
        }, "mirza-offline-delete-model").start()
    }

    /** Names a spoken language in its own script, so a speaker finds it whatever the app's language. */
    private fun languageName(code: String) = when (code) {
        "fa" -> "فارسی"
        "en" -> "English"
        else -> java.util.Locale(code).let { it.getDisplayLanguage(it) }
    }

    /**
     * Makes [language] the spoken one and shows its models. Nothing downloads: when none of them is on the phone,
     * the card says so and dictation stays online until one is.
     */
    private fun pickLanguage(language: String) {
        if (language == OfflineModels.language(context)) return
        val model = OfflineModels.current(context, language)
        OfflineModels.setLanguage(context, language)
        Monitoring.event("offline_language_picked", mapOf("language" to language, "model" to model.id, "on_phone" to OfflineModel.isReady(context, model)))
        renderOffline()
    }

    /** Uses [model], which is on the phone. Off the main thread: releasing the loaded model waits for a decode in progress. */
    private fun pickModel(model: OfflineModelSpec) {
        if (model.id == OfflineModels.current(context, model.language).id) return
        Monitoring.event("offline_model_picked", mapOf("model" to model.id, "on_phone" to true))
        ModelDownloads.want(model)
        offlineActions.removeAllViews(); offlineButtons.removeAllViews()
        Thread({
            OfflineSetup.use(activity, model)
            main.post { if (!activity.isDestroyed) renderOffline() }
        }, "mirza-offline-switch").start()
    }

    /** Asks for [model]'s download (or its rest); the card follows it through [onDownload]. */
    private fun download(model: OfflineModelSpec) {
        Monitoring.event("offline_model_picked", mapOf("model" to model.id, "on_phone" to false))
        if (!ModelDownloads.start(activity, model)) Snack.show(activity, tr("یک دانلود دیگر در جریان است.", "Another download is in progress."))
    }
}
