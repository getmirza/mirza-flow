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
) {
    val caption: String get() = liveCaption?.invoke() ?: fixedCaption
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
}
