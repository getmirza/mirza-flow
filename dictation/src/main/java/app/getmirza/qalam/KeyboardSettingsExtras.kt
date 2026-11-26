package app.getmirza.qalam

import android.app.Activity
import android.view.View

/**
 * One page of a two-level settings screen: a row on the first page ([title], [caption]) that opens [view], or runs
 * [open] instead (a page of its own, such as the dictation history).
 */
class SettingsSection(val title: String, val caption: String, val view: View?, val open: (() -> Unit)? = null)

/**
 * Extra settings pages from the full keyboard app (app.getmirza.keyboard.full): languages, typing, keys, sound
 * (owner, 24 Nov). When set, the settings screen has two levels like Samsung's and SwiftKey's: a list of pages first,
 * each page on its own (owner, 24 Nov). The voice keyboard leaves it null and keeps its one-page settings.
 */
object KeyboardSettingsExtras {
    var sections: ((Activity) -> List<SettingsSection>)? = null

    /** Called each time the settings home shows (the full keyboard asks its first-run question here, spec ا۶). */
    var onShown: ((Activity) -> Unit)? = null
}
