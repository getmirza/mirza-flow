package app.getmirza.qalam

/**
 * Pure state machine and presentation rules for the post-first-dictation offline fallback model.
 *
 * Online users do not download an offline model during onboarding so their first dictation happens with zero friction.
 * Once they have experienced online dictation ([Input.hadFirstDictation]) — or when an existing user has already
 * finished onboarding ([Input.onboardingCompleted]) without downloading an offline model yet — the app offers a
 * lightweight offline backup on the phone. If the network later drops, dictation continues automatically on the phone
 * when the backup is ready, or offers one-tap Wi-Fi queueing right inside the keyboard panel without sending the user
 * to Settings.
 *
 * Turning on this backup never flips [Prefs.useOfflineModel]: online remains the default whenever internet is available.
 */
object OfflineFallback {
    enum class Phase {
        NOT_APPLICABLE,
        OFFER,
        QUEUED_WIFI,
        QUEUED_ANY,
        DOWNLOADING,
        FAILED,
        READY,
        DISMISSED,
    }

    enum class CardAction { DOWNLOAD_NOW, QUEUE_WIFI, STOP, CANCEL_QUEUE, DISMISS }

    data class Input(
        val supported: Boolean,
        val fits: Boolean,
        val signedIn: Boolean,
        val preferOffline: Boolean,
        val modelReady: Boolean,
        val hadFirstDictation: Boolean,
        val onboardingCompleted: Boolean = false,
        val dismissed: Boolean,
        val queued: Boolean,
        val wifiOnly: Boolean,
        val downloading: Boolean,
        val fraction: Float?,
        val error: String?,
        val online: Boolean,
        val metered: Boolean,
        val keptMb: Int,
        val totalMb: Int,
    )

    data class State(
        val phase: Phase,
        val totalMb: Int,
        val keptMb: Int = 0,
        val fraction: Float? = null,
        val error: String? = null,
        val online: Boolean = true,
        val metered: Boolean = false,
    )

    /**
     * Single source of truth deciding what phase the fallback offer/download is in.
     * Precedence: applicability -> already ready -> actively downloading -> queued -> failed ->
     * eligible (had first dictation or completed onboarding) -> dismissed -> offer.
     */
    fun decide(input: Input): State {
        val phase = when {
            !input.supported || !input.fits || !input.signedIn || input.preferOffline -> Phase.NOT_APPLICABLE
            input.modelReady -> Phase.READY
            input.downloading -> Phase.DOWNLOADING
            input.queued -> if (input.wifiOnly) Phase.QUEUED_WIFI else Phase.QUEUED_ANY
            !input.error.isNullOrBlank() -> Phase.FAILED
            !input.hadFirstDictation && !input.onboardingCompleted -> Phase.NOT_APPLICABLE
            input.dismissed -> Phase.DISMISSED
            else -> Phase.OFFER
        }
        return State(
            phase = phase,
            totalMb = input.totalMb,
            keptMb = input.keptMb.coerceIn(0, input.totalMb.coerceAtLeast(0)),
            fraction = input.fraction,
            error = input.error,
            online = input.online,
            metered = input.metered,
        )
    }

    /** What the reusable [OfflineFallbackCard] shows; null when the card should stay hidden. */
    data class CardLook(
        val title: String,
        val body: String,
        val primaryLabel: String?,
        val primaryAction: CardAction?,
        val secondaryLabel: String?,
        val secondaryAction: CardAction?,
        val linkLabel: String? = null,
        val linkAction: CardAction? = null,
        /** -1 = indeterminate progress bar; 0..100 = known percent; null = no progress bar. */
        val progressPercent: Int? = null,
        val progressText: String? = null,
        val errorTone: Boolean = false,
    )

    fun cardLook(state: State): CardLook? {
        val mb = state.totalMb.coerceAtLeast(0)
        val kept = state.keptMb.coerceIn(0, mb)
        return when (state.phase) {
            Phase.NOT_APPLICABLE, Phase.READY, Phase.DISMISSED -> null
            Phase.OFFER -> {
                val title = tr("وقتی اینترنت قطع شد هم بنویسد؟", "Keep writing when the internet drops?")
                val body = tr("یک پشتیبان کم‌حجم روی گوشی ذخیره می‌شود تا در قطعی اینترنت، دیکته روی گوشی ادامه پیدا کند. حالت پیش‌فرض شما همچنان آنلاین می‌ماند.", "A small backup stays on the phone so dictation keeps working without internet. Your default mode stays online.")
                val (primaryLabel, primaryAction, linkLabel, linkAction) = when {
                    !state.online -> Quad(
                        tr("با وصل شدن به وای‌فای دانلود کن ($mb مگابایت)", "Download on Wi-Fi ($mb MB)"),
                        CardAction.QUEUE_WIFI,
                        null,
                        null,
                    )
                    state.metered -> Quad(
                        tr("دانلود با وای‌فای بعدی ($mb مگابایت)", "Download on next Wi-Fi ($mb MB)"),
                        CardAction.QUEUE_WIFI,
                        if (kept > 0) tr("ادامه‌ی دانلود با اینترنت همراه ($kept از $mb مگابایت)", "Continue on mobile data ($kept of $mb MB)")
                        else tr("الان با اینترنت همراه دانلود کن", "Download now on mobile data"),
                        CardAction.DOWNLOAD_NOW,
                    )
                    else -> Quad(
                        if (kept > 0) tr("ادامه‌ی دانلود پشتیبان ($kept از $mb مگابایت)", "Continue backup download ($kept of $mb MB)")
                        else tr("دانلود پشتیبان آفلاین ($mb مگابایت · رایگان)", "Download offline backup ($mb MB · free)"),
                        CardAction.DOWNLOAD_NOW,
                        null,
                        null,
                    )
                }
                CardLook(
                    title = title,
                    body = body,
                    primaryLabel = Dates.persianDigits(primaryLabel),
                    primaryAction = primaryAction,
                    secondaryLabel = tr("فعلاً نه", "Not now"),
                    secondaryAction = CardAction.DISMISS,
                    linkLabel = linkLabel?.let(Dates::persianDigits),
                    linkAction = linkAction,
                )
            }
            Phase.DOWNLOADING -> {
                val frac = state.fraction
                val percent = frac?.let { (it * 100f).toInt().coerceIn(0, 100) } ?: -1
                val progressText = if (frac != null) {
                    val doneMb = ((mb * frac.coerceIn(0f, 1f)) + 0.5f).toInt().coerceIn(0, mb)
                    Dates.persianDigits(tr("$doneMb از $mb مگابایت", "$doneMb of $mb MB"))
                } else {
                    tr("در حال آماده‌سازی…", "Preparing…")
                }
                CardLook(
                    title = tr("در حال دریافت پشتیبان آفلاین…", "Downloading offline backup…"),
                    body = tr("می‌توانید به کار ادامه دهید؛ تکه‌های دریافت‌شده ذخیره می‌شوند.", "You can keep using the app; downloaded parts are kept."),
                    primaryLabel = null,
                    primaryAction = null,
                    secondaryLabel = tr("توقف", "Stop"),
                    secondaryAction = CardAction.STOP,
                    progressPercent = percent,
                    progressText = progressText,
                )
            }
            Phase.QUEUED_WIFI, Phase.QUEUED_ANY -> {
                val body = when {
                    state.phase == Phase.QUEUED_WIFI -> tr("به‌محض وصل شدن به وای‌فای خودکار دانلود می‌شود ($mb مگابایت). حالت پیش‌فرض شما آنلاین می‌ماند.", "Downloads automatically on Wi-Fi ($mb MB). Your default mode stays online.")
                    state.online -> tr("به‌زودی دانلود خودکار ادامه پیدا می‌کند ($mb مگابایت). حالت پیش‌فرض شما آنلاین می‌ماند.", "Download will resume automatically shortly ($mb MB). Your default mode stays online.")
                    else -> tr("به‌محض وصل شدن اینترنت خودکار دانلود می‌شود ($mb مگابایت).", "Downloads automatically once online ($mb MB).")
                }
                val canOverrideMobile = state.phase == Phase.QUEUED_WIFI && state.online && state.metered
                val startingNow = state.phase == Phase.QUEUED_ANY && state.online
                CardLook(
                    title = tr("پشتیبان آفلاین در صف دانلود است", "Offline backup is queued"),
                    body = Dates.persianDigits(body),
                    primaryLabel = null,
                    primaryAction = null,
                    secondaryLabel = tr("لغو", "Cancel"),
                    secondaryAction = CardAction.CANCEL_QUEUE,
                    linkLabel = if (canOverrideMobile) tr("الان با اینترنت همراه دانلود کن", "Download now on mobile data") else null,
                    linkAction = if (canOverrideMobile) CardAction.DOWNLOAD_NOW else null,
                    progressPercent = if (startingNow) -1 else null,
                    progressText = if (startingNow) tr("در حال شروع دانلود…", "Starting download…") else null,
                )
            }
            Phase.FAILED -> {
                val canRetryNow = state.online && !state.metered
                CardLook(
                    title = tr("دانلود پشتیبان کامل نشد", "Backup download didn't finish"),
                    body = state.error.orEmpty(),
                    primaryLabel = if (canRetryNow) tr("تلاش دوباره", "Try again") else tr("با وصل شدن به وای‌فای دانلود کن", "Download on Wi-Fi"),
                    primaryAction = if (canRetryNow) CardAction.DOWNLOAD_NOW else CardAction.QUEUE_WIFI,
                    secondaryLabel = tr("فعلاً نه", "Not now"),
                    secondaryAction = CardAction.DISMISS,
                    errorTone = true,
                )
            }
        }
    }

    /** What the voice keyboard panel shows when dictation stopped with `no_internet` and no model is on the phone. */
    data class KeyboardRecovery(val message: String, val queueLabel: String?, val canImport: Boolean)

    fun keyboardNoInternet(
        supported: Boolean,
        fits: Boolean,
        modelReady: Boolean,
        queued: Boolean,
        wifiOnly: Boolean,
        downloading: Boolean,
        totalMb: Int,
        canImport: Boolean,
        audioKept: Boolean,
    ): KeyboardRecovery? {
        if (modelReady || !supported || !fits) return null
        if (downloading) {
            return KeyboardRecovery(
                message = tr("پشتیبان آفلاین در حال دانلود است…", "Offline backup is downloading…"),
                queueLabel = null,
                canImport = false,
            )
        }
        if (queued) {
            return KeyboardRecovery(
                message = if (wifiOnly) {
                    tr("اینترنت نیست؛ با وصل شدن به وای‌فای، پشتیبان آفلاین دانلود می‌شود.", "No internet; offline backup will download on Wi-Fi.")
                } else {
                    tr("اینترنت نیست؛ به‌محض وصل شدن اینترنت، پشتیبان آفلاین دانلود می‌شود.", "No internet; offline backup will download once online.")
                },
                queueLabel = null,
                canImport = canImport,
            )
        }
        return KeyboardRecovery(
            message = if (audioKept) DictationController.AUDIO_KEPT_TEXT else NoInternet.needsModel(),
            queueLabel = Dates.persianDigits(tr("دانلود با وای‌فای ($totalMb مگابایت)", "Download on Wi-Fi ($totalMb MB)")),
            canImport = canImport,
        )
    }

    private data class Quad(
        val primaryLabel: String,
        val primaryAction: CardAction,
        val linkLabel: String?,
        val linkAction: CardAction?,
    )
}
