package app.getmirza.qalam

import app.getmirza.library.TextAsk

/**
 * What a recording's page says and offers while the recording has no text: the one place that decides it. A page
 * without a text always has either a button that gets the text or a line saying that it is coming; never an empty
 * page, and never a pointer to a menu (owner, 27 Dec: the first recording ended on an empty page). Pure.
 */
object TextAsks {
    /** What a button of the page does; PHONE_MODEL brings the free model to the phone. */
    enum class Do { SIGN_IN, START, RESTORE, PHONE_MODEL }

    data class Now(
        val job: TextJob,
        /** Its text is in line or being made. */
        val running: Boolean = false,
        /** The job is moving in this process right now. */
        val working: Boolean = false,
        val uploadPercent: Int? = null,
        val phonePercent: Int? = null,
        val waitsForPhone: Boolean = false,
        /** The account is being looked through for its text. */
        val lookedFor: Boolean = false,
        /** The account could not be reached for that look. */
        val lookFailed: Boolean = false,
        /** The text was made once and this phone cannot read it any more. */
        val lost: Boolean = false,
        val signedIn: Boolean = false,
        val phoneReady: Boolean = false,
        /** The size of the free speech model, when this phone can run one. */
        val modelMb: Int? = null,
        val downloading: Boolean = false,
        val downloadPercent: Int? = null,
        /** Why the last download of the model failed. */
        val downloadError: String? = null,
    )

    data class Plan(val ask: TextAsk, val primary: Do? = null, val secondary: Do? = null)

    fun of(n: Now): Plan? {
        fun percent(p: Int) = Dates.persianDigits(p.toString()) + tr("٪", "%")
        val close = tr("می‌توانید صفحه را ببندید؛ متن خودش می‌آید.", "You can close this page; the text will come by itself.")
        fun coming(words: String) = Plan(TextAsk("$words\n$close", progress = true))
        if (n.lookedFor) return Plan(TextAsk(tr("در حساب شما دنبال متن این ضبط می‌گردیم…", "Looking for this recording's text in your account…"), progress = true))
        if (n.lost) {
            val words = tr("متن این ضبط روی این گوشی پیدا نشد. می‌شود آن را از حسابتان برگرداند.", "This recording's text wasn't found on this phone. It can be brought back from your account.")
            return if (n.signedIn) Plan(TextAsk(words, tr("برگرداندن متن", "Bring the text back")), Do.RESTORE)
            else Plan(TextAsk(words, tr("ورود و برگرداندن متن", "Sign in and bring it back")), Do.SIGN_IN)
        }
        if (n.job.done) return null
        // Only a recording that asked for its text gets it when the model arrives ([LibraryTranscriber.recheckWaiting]).
        val waitsForModel = n.running || FileStates.isSignInError(n.job.error)
        if (n.downloading && waitsForModel && !n.phoneReady && !n.signedIn) {
            return coming(tr("مدل نوشتن روی گوشی دانلود می‌شود", "The on-phone model is downloading") + n.downloadPercent?.let { " · ${percent(it)}" }.orEmpty())
        }
        if (n.running) {
            val phase = FileStates.textPhase(n.job, n.working, n.uploadPercent)
            return when {
                n.phonePercent != null -> coming(tr("در حال نوشتن روی گوشی", "Writing on the phone") + " · ${percent(n.phonePercent)}")
                phase == TextPhase.UPLOADING -> coming(tr("در حال ارسال ضبط", "Uploading the recording") + n.uploadPercent?.let { " · ${percent(it)}" }.orEmpty())
                phase == TextPhase.WAITING && n.waitsForPhone -> Plan(TextAsk(tr("در نوبت نوشتن روی گوشی. اگر باتری کم باشد، بعد از شارژ نوشته می‌شود.", "In line to be written on the phone. If the battery is low, it is written after charging."), progress = true))
                phase == TextPhase.WAITING -> Plan(TextAsk(tr("در نوبت نوشتن. اگر اینترنت قطع است، وقتی وصل شوید متن خودش می‌آید.", "In line. If you are offline, the text comes by itself once you are connected."), progress = true))
                else -> coming(tr("در حال نوشتن متن", "Writing the text"))
            }
        }
        // It may be in the account: looking again is free, so that comes before a new text.
        if (n.lookFailed && n.signedIn) return Plan(TextAsk(tr("حساب شما در دسترس نبود. شاید متن این ضبط آنجا باشد.", "Your account couldn't be reached. This recording's text may be there."), tr("دوباره بگرد", "Look again"), error = true), Do.RESTORE)
        val failedDownload = n.downloadError?.takeIf { waitsForModel }
        if (!n.signedIn && !n.phoneReady) return Plan(
            TextAsk(
                failedDownload ?: tr("ضبط ذخیره شد. برای متن، خلاصه و صورت‌جلسه وارد شوید.", "The recording is saved. Sign in for its text, summary and minutes."),
                action = tr("ورود و گرفتن متن", "Sign in and get the text"),
                second = n.modelMb?.let { mb -> tr("بدون ورود: فقط متن، روی گوشی (${Dates.persianDigits(mb.toString())} مگابایت دانلود)", "Without signing in: text only, on the phone ($mb MB download)") },
                error = failedDownload != null,
            ),
            Do.SIGN_IN, Do.PHONE_MODEL.takeIf { n.modelMb != null },
        )
        // An error saved while signed out no longer says what is wrong once there is a way to write the text.
        val error = n.job.error?.takeUnless { FileStates.isSignInError(it) }
        // The phone could not write it: the account is the other way, not only the same try again.
        val account = tr("ورود و گرفتن متن با حساب", "Sign in and get it with your account").takeIf { !n.signedIn }
        return if (error != null) Plan(TextAsk(error, tr("دوباره امتحان کنید", "Try again"), account, error = true), Do.START, Do.SIGN_IN.takeIf { account != null })
        else Plan(TextAsk(tr("هنوز متنی برای این ضبط گرفته نشده.", "No text has been made for this recording yet."), tr("گرفتن متن", "Get the text")), Do.START)
    }

    /**
     * The same for a link or a document: [phoneReads] when the phone can read it itself now, [phoneCanRead] once its
     * free model ([modelMb]) is here.
     */
    fun ofSource(
        done: Boolean, error: String?, signedIn: Boolean, phoneReads: Boolean, phoneCanRead: Boolean,
        working: Boolean = true,
        /** The page being read on the phone, and how many there are. */
        page: Pair<Int, Int>? = null,
        modelMb: Int = 0,
        downloadPercent: Int? = null,
        downloadError: String? = null,
    ): Plan? {
        val close = tr("می‌توانید صفحه را ببندید؛ متن خودش می‌آید.", "You can close this page; the text will come by itself.")
        fun coming(words: String) = Plan(TextAsk(Dates.persianDigits("$words\n$close"), progress = true))
        val phoneWaits = phoneCanRead && !phoneReads && !signedIn
        return when {
            done -> null
            page != null -> coming(tr("در حال خواندن روی همین گوشی، صفحه‌ی ${page.first} از ${page.second}", "Reading on this phone, page ${page.first} of ${page.second}"))
            phoneWaits && downloadPercent != null -> coming(tr("مدل خواندن روی گوشی دانلود می‌شود · $downloadPercent٪", "The on-phone reader is downloading · $downloadPercent%"))
            error == null -> if (working) coming(tr("در حال آماده شدن.", "Being prepared.")) else coming(tr("در نوبت خواندن. اگر اینترنت قطع است، وقتی وصل شوید ادامه می‌یابد.", "In line. If you are offline, it goes on once you are connected."))
            FileStates.isSignInError(error) && !signedIn && !phoneReads -> Plan(
                TextAsk(downloadError?.takeIf { phoneWaits } ?: tr("این مورد ذخیره شد. برای متن و خلاصه‌اش وارد شوید.", "It is saved. Sign in for its text and summary."), tr("ورود و گرفتن متن", "Sign in and get the text"),
                    Dates.persianDigits(tr("بدون ورود: فقط متن، روی گوشی ($modelMb مگابایت دانلود)", "Without signing in: text only, on the phone ($modelMb MB download)")).takeIf { phoneCanRead },
                    error = downloadError != null && phoneWaits),
                Do.SIGN_IN, Do.PHONE_MODEL.takeIf { phoneCanRead },
            )
            FileStates.isSignInError(error) -> Plan(TextAsk(tr("هنوز متنی برای این مورد گرفته نشده.", "No text has been made for this yet."), tr("گرفتن متن", "Get the text")), Do.START)
            else -> Plan(TextAsk(error, tr("دوباره امتحان کنید", "Try again"), error = true), Do.START)
        }
    }
}
