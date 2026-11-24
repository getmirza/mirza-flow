package app.getmirza.qalam

import android.app.Activity
import android.view.View

/**
 * Extra rows for the end of [KeyboardSettingsCard]. The full keyboard app (app.getmirza.keyboard.full) sets this to
 * add its keys settings: languages and key preview (owner, 24 Nov). The voice keyboard leaves it null and is unchanged.
 */
object KeyboardSettingsExtras {
    var build: ((Activity) -> View)? = null
}
