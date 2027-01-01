package app.getmirza.qalam

import android.app.Activity
import android.view.View

/**
 * One page of a two-level settings screen: a row on the first page ([title], [caption]) that opens [view], or runs
 * [open] instead (a page of its own, such as the dictation history). With [liveCaption] the caption is read each time
 * it is shown, so it follows what the page changed (the languages that are on).
 */
class SettingsSection(
    val title: String,
    private val fixedCaption: String,
    val view: View?,
    private val liveCaption: (() -> String)? = null,
    val open: (() -> Unit)? = null,
    /** The row's icon on the settings list (owner, 3 Dec: every row has one). */
    val icon: Icon? = null,
    /** Which headed group of the settings list the row is in ([Group]). */
    val group: Group = Group.KEYBOARD,
) {
    val caption: String get() = liveCaption?.invoke() ?: fixedCaption

    /**
     * The settings list's headed groups, in the order shown (owner, 3 Dec: short headed sections, the most used first).
     */
    enum class Group(val title: () -> String) {
        KEYBOARD({ tr("کیبورد", "Keyboard") }),
        DICTATION({ tr("دیکته", "Dictation") }),
        ACCOUNT({ tr("حساب و اشتراک", "Account and plan") }),
        // Privacy has one row of its own name: it shares a heading with help (review, 3 Dec).
        HELP({ tr("حریم خصوصی و راهنما", "Privacy and help") }),
    }
}

/**
 * Extra settings pages from the full keyboard app (app.getmirza.keyboard.full): languages, typing, keys, sound
 * (owner, 24 Nov). When set, the settings screen has two levels like Samsung's and SwiftKey's: a list of pages first,
 * each page on its own (owner, 24 Nov). The voice keyboard leaves it null and keeps its one-page settings.
 */
object KeyboardSettingsExtras {
    var sections: ((Activity) -> List<SettingsSection>)? = null

    /**
     * A short card for the top of the settings home, or null (the full keyboard's words question after a few days of
     * use, owner 1 Dec). The card calls its second argument once answered, to be taken away.
     */
    var topCard: ((Activity, () -> Unit) -> View?)? = null

    /** The first run's «which keyboard before» page (owner, 15 Dec 2026), from the full keyboard; null: no such page. */
    var previousKeyboard: PreviousKeyboardPage? = null

    /** The first run's models page (owner, 15 Dec 2026), from the full keyboard; null: no such page. */
    var models: ModelsPage? = null

    /** The keyboard settings kept on the account (owner, 22 Dec 2026), from the full keyboard; null: nothing is offered. */
    var accountSettings: AccountSettingsOffer? = null
}

/**
 * The first run's «استفاده از تنظیمات حسابم» (owner, 22 Dec 2026): a signed-in person whose account already keeps
 * keyboard settings is not asked the setup questions; the account's settings are offered, chosen by default, with
 * «تنظیم از نو» beside them. Every answer comes on the main thread; none of them can hold the first run.
 */
interface AccountSettingsOffer {
    /** A sign-in just finished: the account is read now, so the answer is there when the first run needs it. */
    fun prefetch(activity: Activity)

    /**
     * [done] once, soon: true when the account has settings to offer. False signed out, with none kept, when the
     * person already answered, and when the account could not be read in time (the questions are asked instead).
     */
    fun available(activity: Activity, done: (Boolean) -> Unit)

    /** The account's settings are set on this phone; [done] false when that failed (the questions are asked instead). */
    fun use(activity: Activity, done: (Boolean) -> Unit)

    /** «تنظیم از نو»: the questions are asked, and what is set up here is saved to the account. */
    fun fresh(activity: Activity)
}

/** The choices of the first run's «قبلاً با کدام کیبورد تایپ می‌کردید؟» page; the full keyboard knows the layouts. */
interface PreviousKeyboardPage {
    /** The person already answered (or the page is not needed): the first run does not ask. */
    fun answered(activity: Activity): Boolean

    /** The list of keyboards, the one this phone used before first and chosen; a tap sets the keys like it at once. */
    fun choices(activity: Activity): View

    /** «ادامه»: the shown choice is the answer. */
    fun done(activity: Activity)
}

/**
 * The first run's «مدل‌های میرزا» page (owner, 15 Dec 2026): the next-word model of the keys and the voice print of
 * «صدای من» are downloaded in the first run, not found by chance later. Skipped: the keys work with the dictionaries
 * and the keyboard reminds now and then.
 */
interface ModelsPage {
    /** The person already answered this page (downloaded, or «بعداً»): the first run does not ask again. */
    fun answered(activity: Activity): Boolean

    /** The page's rows; [redraw] is called when a download moves on. */
    fun view(activity: Activity, redraw: () -> Unit): View

    /** The first run shows the page: the speech models come by themselves, on Wi-Fi. */
    fun begin(activity: Activity) = Unit

    /**
     * «دانلود و ادامه»: the next-word model starts downloading, on any network (the person asked for it). With [done],
     * «صدای من» is taken too (its model downloads, the recording opens); [done] runs once that is over.
     */
    fun download(activity: Activity, done: (() -> Unit)? = null)

    /** «بعداً»: nothing more is downloaded than [begin] started; the keyboard reminds later. */
    fun later(activity: Activity)

    /** The page is going away; downloads go on. */
    fun detach()
}
