package app.getmirza.qalam

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Whether this build has the floating dictation button at all (owner, 21 Nov: "keep the feature, turn it off with a
 * flag"). A build made with -PfloatingButton=false drops the overlay permission and the accessibility service from
 * its manifest, so Google Play Protect has less reason to warn when it is installed from the site; the code stays.
 * The check reads the manifest itself, so there is one switch and no second setting to keep in step.
 */
object FloatingButton {
    @Volatile private var cached: Boolean? = null

    fun isAvailable(context: Context): Boolean = cached ?: runCatching {
        context.packageManager.getServiceInfo(ComponentName(context, FlowAccessibilityService::class.java), 0)
        true
    }.getOrElse { it !is PackageManager.NameNotFoundException }.also { cached = it }
}
