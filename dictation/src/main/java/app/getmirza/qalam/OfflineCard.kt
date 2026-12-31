package app.getmirza.qalam

import android.app.Activity
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar

/**
 * «حالت دیکته»: online (Mirza account) or offline (on the phone, with a model the user downloads). Shared by the full
 * app's account page and the keyboard app (docs/APP_SPLIT_PLAN_2026-11.md). Call [refresh] when the page shows, and
 * [destroy] when it closes.
 *
 * Words for users only (owner, 17 Nov: no technical terms, no model names): a level (light, balanced, accurate),
 * what it gives in everyday words, and its size.
 */
class OfflineCard(
    private val activity: Activity,
    private val prefs: Prefs,
    private val compact: Boolean = false,
    /** Only the language and the levels, with no online/offline choice (the first run: offline is already chosen). */
    private val chooserOnly: Boolean = false,
    /** The models are listed with dictation online too («اشتراک‌ها», owner, 3 Dec: "my offline models and my options"). */
    private val modelsAlways: Boolean = false,
    /** After every redraw; the first run enables «ادامه» when a level is on the phone. */
    private val onChanged: () -> Unit = {},
) {
    private val context get() = activity
    private val main = Handler(Looper.getMainLooper())
    private val offlineState = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)
    private val offlineActions = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    /** «حذف همه‌ی فایل‌های آفلاین», always last. */
    private val offlineButtons = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    /** The online/offline choice in [compact] mode, at the end of the title line. */
    private val modeSlot = LinearLayout(activity)
    private val ownVoice = OwnVoiceRow(activity) { renderOffline() }

    /** Draws the card again when the download moves on; says so when a model became ready. */
    private val onDownload = ModelDownloads.Listener { finished ->
        if (activity.isDestroyed) return@Listener
        renderOffline()
        finished?.let { m ->
            val used = OfflineModels.current(context, m.language).id == m.id
            Snack.show(activity, if (used) tr("کیفیت «${m.label()}» دانلود شد و فعال است", "${m.label()} is downloaded and on")
            else tr("کیفیت «${m.label()}» دانلود شد؛ برای فعال کردن، رویش بزنید", "${m.label()} is downloaded; tap it to turn it on"))
        }
    }

    init { ModelDownloads.listen(onDownload) }

    /**
     * The full card (account page), or with [compact] a plain row without card chrome for a settings list
     * (keyboard app): the title, the online/offline choice, and the offline choices under it.
     */
    val view: View = if (chooserOnly) LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(offlineActions, LinearLayout.LayoutParams(MATCH, WRAP))
        addView(offlineButtons, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
    } else if (compact) LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, context.dp(12), 0, context.dp(12))
        // Same shape as the other settings rows: the name on one side, the choice at the other end.
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(context.text(TITLE(), MirzaTokens.Type.body1), LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(modeSlot)
        })
        addView(offlineActions, LinearLayout.LayoutParams(MATCH, WRAP))
        addView(offlineState, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
        addView(offlineButtons, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4) })
    } else context.card {
        addView(context.cardTitle(TITLE()))
        addView(offlineState)
        addView(offlineActions, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
        addView(offlineButtons, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    fun refresh() = renderOffline()

    /** The page is closing; a download in progress goes on and is shown again when the page opens. */
    fun destroy() {
        ModelDownloads.unlisten(onDownload)
        ownVoice.detach()
    }

    /**
     * Online or offline, the same choice as the first run's (owner, 10 Nov). Offline shows two choices (owner, 17 Nov):
     * the language one speaks, then the level of that language's model, each with its own state (on, downloaded,
     * downloading, half downloaded, not downloaded). Nothing downloads by itself: the user asks for a level, and can
     * still choose among the others while it comes. Until one level of the language is on the phone, dictation stays
     * online.
     */
    private fun renderOffline() {
        offlineActions.removeAllViews(); offlineButtons.removeAllViews()
        modeSlot.removeAllViews()
        offlineState.setTextColor(MirzaTokens.textSecondary)
        offlineState.visibility = View.VISIBLE
        if (!OfflineSetup.isSupported()) {
            offlineState.text = tr("این گوشی دیکته‌ی بدون اینترنت را پشتیبانی نمی‌کند؛ دیکته با اینترنت انجام می‌شود.", "This phone can't dictate without internet; dictation uses the internet.")
            return
        }
        val ready = prefs.isOfflineModelDownloaded()
        val offline = prefs.useOfflineModel || chooserOnly
        val model = OfflineModels.current(context)
        val busy = ModelDownloads.state
        if (!chooserOnly) (if (compact) modeSlot else offlineActions).addView(segmented(context, listOf(tr("آنلاین", "Online"), tr("آفلاین", "Offline")), if (offline) 1 else 0) { i ->
            val chosen = i == 1
            if (chosen == prefs.useOfflineModel) return@segmented
            prefs.useOfflineModel = chosen
            if (chosen) OfflineFallbackDownloads.cancelQueue(context)
            Monitoring.event("processing_mode_changed", mapOf("mode" to if (chosen) "offline" else "online", "engine_ready" to prefs.isOfflineModelDownloaded(), "model" to model.id))
            renderOffline()
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { bottomMargin = if (compact) 0 else context.dp(8) })
        if (offline || modelsAlways) {
            val languages = OfflineModels.languages
            offlineActions.addView(label(tr("زبانی که صحبت می‌کنید", "The language you speak")))
            offlineActions.addView(segmented(context, languages.map { languageName(it) }, languages.indexOf(model.language)) { i ->
                pickLanguage(languages[i])
            }.apply { for (c in 0 until childCount) getChildAt(c).layoutParams = LinearLayout.LayoutParams(0, context.dp(36), 1f) },
                LinearLayout.LayoutParams(MATCH, WRAP))
            // The first run explains this above the chooser, and has no online to fall back on yet.
            if (offline && !ready && !chooserOnly) offlineActions.addView(notice(tr("برای این زبان هنوز چیزی دانلود نشده. یکی از سطح‌های زیر را دانلود کنید؛ تا آن موقع دیکته با اینترنت انجام می‌شود.", "Nothing is downloaded for this language yet. Download one of the levels below; until then dictation uses the internet.")))
            offlineActions.addView(label(tr("کیفیت", "Quality")))
            // Light to accurate; the old model is listed only while it is the one on.
            val models = OfflineModels.listed(model.language, model)
            // An earlier model is in use and the recommended one is not here yet: say so once (owner, 3 Dec).
            models.firstOrNull { it.recommended }?.takeIf { !model.recommended && !OfflineModel.isReady(context, it) }?.let { rec ->
                offlineActions.addView(notice(OfflineCard.recommendedNotice(rec.language, OfflineModels.downloadMb(rec, true))))
            }
            val ram = totalRamMb()
            preselected = if (chooserOnly && !ready && busy == null) models.firstOrNull { it.offered && OfflineModels.fits(it, ram) } else null
            offlineActions.addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = UiStyle.rect(Color.TRANSPARENT, context.dp(MirzaTokens.Radius.SHAPE), MirzaTokens.divider, context.dp(1))
                models.forEachIndexed { i, m ->
                    if (i > 0) addView(rowDivider(context))
                    addView(modelRow(m, active = m.id == model.id, fits = OfflineModels.fits(m, ram), busy = busy, offline = offline))
                }
            }, LinearLayout.LayoutParams(MATCH, WRAP))
            // «صدای من» (owner, 4 Dec) works on offline dictation, so it shows once a model is on the phone.
            if (ready && !chooserOnly) offlineActions.addView(ownVoice.view(), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
        }
        offlineState.text = when {
            offline && ready -> tr("دیکته روی خود گوشی و بدون اینترنت انجام می‌شود. متن مرتب‌سازی نمی‌شود.", "Dictation runs on the phone, without internet. The text isn't tidied.")
            offline || compact -> ""
            ready -> tr("دقیق‌تر و با متن مرتب. اگر اینترنت نباشد، خودکار روی گوشی ادامه می‌دهد.", "More accurate, with tidy text. Without internet it carries on on the phone.")
            else -> tr("دقیق‌تر و با متن مرتب. برای دیکته بدون اینترنت «آفلاین» را بزنید.", "More accurate, with tidy text. To dictate without internet, choose Offline.")
        }
        offlineState.visibility = if (offlineState.text.isEmpty()) View.GONE else View.VISIBLE
        // A pack from another phone (owner, 2 Dec): no download needed.
        if ((offline || modelsAlways) && busy == null && OfflinePackSharing.canImport(context)) {
            val label = if (chooserOnly) tr("مدل را از گوشی دیگری داری؟", "Have the model from another phone?") else tr("نصب از فایل", "Install from a file")
            val open = {
                Monitoring.event("offline_pack_import_opened", mapOf("from" to if (chooserOnly) "onboarding" else "settings"))
                OfflinePackSharing.openImport(activity)
            }
            // The first run with no network (coordinator, 2 Dec): a file from another phone is the only way on, so the
            // link becomes the main button.
            if (chooserOnly && !ready && !OfflineEngine.isOnline(context)) {
                offlineButtons.addView(context.primaryButton(label) { open() }, LinearLayout.LayoutParams(MATCH, WRAP))
            } else {
                offlineButtons.addView(context.textButton(label) { open() }
                    .apply { setTextColor(MirzaTokens.Accent.primary) }, LinearLayout.LayoutParams(WRAP, WRAP))
            }
        }
        if ((offline || modelsAlways) && ready && busy == null && !chooserOnly) {
            offlineButtons.addView(context.textButton(tr("حذف همه‌ی فایل‌های آفلاین", "Delete all offline files")) {
                prefs.useOfflineModel = false
                offlineActions.removeAllViews(); offlineButtons.removeAllViews()
                Thread({
                    OfflineSetup.delete(activity)
                    main.post { if (!activity.isDestroyed) renderOffline() }
                }, "mirza-offline-delete").start()
            }.apply { setTextColor(MirzaTokens.textSecondary) }, LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.START })
        }
        onChanged()
    }

    private fun label(value: String) = context.text(value, MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply {
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(16); bottomMargin = context.dp(6) }
    }

    /** A soft yellow box for the one thing the user should know now. */
    private fun notice(value: String) = context.text(value, MirzaTokens.Type.caption, MirzaTokens.soft(Tone.WARN).text).apply {
        background = UiStyle.rect(MirzaTokens.soft(Tone.WARN).background, context.dp(MirzaTokens.Radius.SHAPE))
        setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(12) }
    }

    /**
     * One level, as one row: a round mark (filled when on), the level's name with a small tag for its state, a line
     * with what it gives and its size, and at the end one small action (download, stop, delete). Tapping a downloaded
     * row turns it on; tapping one not downloaded downloads it.
     */
    private fun modelRow(spec: OfflineModelSpec, active: Boolean, fits: Boolean, busy: ModelDownloads.State?, offline: Boolean): View {
        val onPhone = OfflineModel.isReady(context, spec)
        val coming = busy?.modelId == spec.id
        val totalMb = mb(spec.downloadBytes)
        val keptMb = if (onPhone || coming) 0 else mb(OfflineModel.bytesOnPhone(context, spec))
        // Owner, 2 Dec: a downloaded model goes to another phone as one file (engine and model), size shown.
        val shareable = onPhone && busy == null && !chooserOnly && OfflinePackShare.mayShare(spec) && EnginePack.isInstalled(context) && OfflinePackSharing.canShare(context)
        val look = OfflineRowLook.look(onPhone, active, offline, coming, busy?.fraction, keptMb, fits, otherBusy = busy != null && !coming, shareable = shareable)
        val canDownload = OfflineRowLook.Action.DOWNLOAD in look.actions || OfflineRowLook.Action.CONTINUE in look.actions
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(12), context.dp(12), context.dp(4), context.dp(12))
            background = pressable(context)
            when {
                OfflineRowLook.Action.USE in look.actions -> setOnClickListener { pickModel(spec) }
                canDownload -> setOnClickListener { download(spec) }
            }
            if (!onPhone && !coming && (!fits || busy != null)) alpha = 0.55f
        }
        row.addView(mark(on = (active && onPhone) || spec == preselected, available = onPhone || spec == preselected), LinearLayout.LayoutParams(context.dp(20), context.dp(20)).apply { marginEnd = context.dp(12) })
        val middle = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        middle.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(context.text(spec.label(), MirzaTokens.Type.subtitle2))
            look.tag?.let { t -> addView(context.chip(t, look.tone ?: Tone.MUTED), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = context.dp(8) }) }
        })
        val size = when {
            coming && busy!!.fraction != null -> tr("${mb(spec.downloadBytes * busy.fraction!!.toDouble())} از $totalMb مگابایت", "${mb(spec.downloadBytes * busy.fraction!!.toDouble())} of $totalMb MB")
            keptMb > 0 -> tr("$keptMb از $totalMb مگابایت", "$keptMb of $totalMb MB")
            else -> tr("$totalMb مگابایت", "$totalMb MB")
        }
        middle.addView(context.text(Dates.persianDigits(spec.note() + tr("، ", ", ") + size), MirzaTokens.Type.caption, MirzaTokens.textSecondary),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(2) })
        if (coming) {
            val pct = busy?.fraction?.let { (it * 100f).toInt().coerceIn(0, 100) }
            middle.addView(ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                styleMirza()
                isIndeterminate = pct == null
                if (pct != null) progress = pct
            }, LinearLayout.LayoutParams(MATCH, context.dp(6)).apply { topMargin = context.dp(6) })
        }
        if (OfflineRowLook.Action.SHARE in look.actions) {
            val shareSize = OfflinePackSharing.sizeText(spec)
            middle.addView(context.textButton(tr("ارسال به گوشی دیگر ($shareSize)", "Send to another phone ($shareSize)")) { share(spec) }.apply {
                setTextColor(MirzaTokens.Accent.primary)
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = context.dp(4) })
        }
        ModelDownloads.errors[spec.id]?.let { middle.addView(context.text(it, MirzaTokens.Type.caption, MirzaTokens.Accent.error), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4) }) }
        row.addView(middle, LinearLayout.LayoutParams(0, WRAP, 1f))
        // Downloading: a ring that fills with the percent, beside «توقف» (owner, 3 Dec: circular progress).
        look.ring?.let { r ->
            row.addView(ProgressRing(activity).apply { percent = r.takeIf { it != OfflineRowLook.TURNING } },
                LinearLayout.LayoutParams(context.dp(24), context.dp(24)).apply { marginStart = context.dp(8) })
        }
        if (OfflineRowLook.Action.STOP in look.actions) row.addView(context.iconButton(Icon.STOP, tr("توقف دانلود", "Stop download"), MirzaTokens.textSecondary) {
            val active = ModelDownloads.state
            if (active?.modelId == spec.id && active.fallback) {
                OfflineFallbackDownloads.stop(activity)
            } else {
                ModelDownloads.stop()
            }
        })
        if (OfflineRowLook.Action.DELETE in look.actions) row.addView(context.iconButton(Icon.TRASH, tr("حذف", "Delete"), MirzaTokens.textSecondary) { deleteModel(spec) })
        if (canDownload) row.addView(context.iconButton(Icon.CLOUD_DOWNLOAD, if (OfflineRowLook.Action.CONTINUE in look.actions) tr("ادامه‌ی دانلود", "Continue download") else tr("دانلود", "Download"), MirzaTokens.Accent.primary) { download(spec) })
        return row
    }

    /** The round mark at the start of a row: filled when this level is on, a ring when it can be turned on. */
    private fun mark(on: Boolean, available: Boolean) = FrameLayout(activity).apply {
        val ring = if (on) MirzaTokens.ink else if (available) MirzaTokens.grey400 else MirzaTokens.divider
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setStroke(context.dp(2), ring)
            setColor(Color.TRANSPARENT)
        }
        if (on) addView(View(activity).apply {
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(MirzaTokens.ink) }
        }, FrameLayout.LayoutParams(context.dp(10), context.dp(10), Gravity.CENTER))
    }

    private fun mb(bytes: Long) = ((bytes + 500_000) / 1_000_000).toInt()
    private fun mb(bytes: Double) = mb(bytes.toLong())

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
     * Makes [language] the spoken one and shows its levels. Nothing downloads: when none of them is on the phone,
     * the card says so and dictation stays online until one is.
     */
    private fun pickLanguage(language: String) {
        if (language == OfflineModels.language(context)) return
        val model = OfflineModels.current(context, language)
        OfflineModels.setLanguage(context, language)
        Monitoring.event("offline_language_picked", mapOf("language" to language, "model" to model.id, "on_phone" to OfflineModel.isReady(context, model)))
        renderOffline()
    }

    /** Builds the share file off the main thread, then opens the share sheet. */
    private fun share(model: OfflineModelSpec) {
        Snack.show(activity, tr("در حال آماده کردن فایل…", "Preparing the file…"))
        Thread({
            val intent = runCatching { OfflinePackSharing.shareIntent(activity, model) }
            main.post {
                if (activity.isDestroyed) return@post
                // The file is removed when the share sheet returns (OfflinePackSharing.onShareReturned) and at app start.
                intent.fold({ runCatching { activity.startActivityForResult(it, OfflinePackSharing.REQ_SHARE) } }, {
                    Snack.show(activity, tr("فایل آماده نشد؛ دوباره امتحان کنید.", "The file couldn't be prepared; try again."))
                })
            }
        }, "mirza-offline-share").start()
    }

    /** Turns on [model], which is on the phone. Off the main thread: releasing the loaded model waits for a decode in progress. */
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

    /**
     * The first run's chooser (alpha62): the light level is chosen from the start, so one tap on «ادامه» downloads it.
     * Null once one is on the phone or downloading.
     */
    var preselected: OfflineModelSpec? = null
        private set

    /** Starts the preselected level's download; false when there is none. */
    fun downloadPreselected(): Boolean {
        val model = preselected ?: return false
        download(model)
        return true
    }

    /** Asks for [model]'s download (or its rest); the card follows it through [onDownload]. */
    private fun download(model: OfflineModelSpec) {
        Monitoring.event("offline_model_picked", mapOf("model" to model.id, "on_phone" to false))
        if (!ModelDownloads.start(activity, model)) Snack.show(activity, tr("یک دانلود دیگر در جریان است.", "Another download is in progress."))
    }

    companion object {
        /** The card's name; the floating button's message points here. */
        val TITLE = { tr("حالت دیکته", "Dictation mode") }

        /** An earlier model is in use and the recommended one is not on the phone yet (owner, 3 Dec: name it). */
        fun recommendedNotice(language: String, mb: Int): String = Dates.persianDigits(if (language == "en") tr(
            "مدل پیشنهادی انگلیسی تازه است: سبک‌تر، با متن همان لحظه. یک بار حدود $mb مگابایت دانلود می‌شود و جای مدل فعلی را می‌گیرد.", "The recommended English model is new: lighter, with live text. One download of about $mb MB, and it takes the current one's place.") else tr(
            "مدل پیشنهادی (شنوا ریزه ۱٫۵) تازه است: دقیق‌تر و کم‌حجم‌تر، با متن همان لحظه. یک بار حدود $mb مگابایت دانلود می‌شود و جای مدل فعلی را می‌گیرد.", "The recommended model (Shenava Rizeh 1.5) is new: more accurate and smaller, with live text. One download of about $mb MB, and it takes the current one's place."))
    }
}
