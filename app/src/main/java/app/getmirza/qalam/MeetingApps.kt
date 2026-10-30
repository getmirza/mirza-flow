package app.getmirza.qalam

/**
 * Which apps are meeting or call apps, so the bubble can offer "ضبط جلسه" while one of them is in front.
 * The phone cannot tell us a call is really running, only which app is open; so the offer is a small
 * button the user may ignore, never something that starts by itself.
 */
object MeetingApps {
    private val packages = setOf(
        "com.google.android.apps.tachyon", // Google Meet
        "ir.nasim", // Bale
        "com.whatsapp",
        "us.zoom.videomeetings",
        "com.microsoft.teams",
        "com.skype.raider",
        "org.thoughtcrime.securesms", // Signal
        "ir.resaneh1.iptv", // Rubika
    )

    // Phone apps differ by maker; these are the common ones for the call screen.
    private val phonePackages = setOf(
        "com.android.dialer",
        "com.google.android.dialer",
        "com.samsung.android.incallui",
        "com.android.incallui",
        "com.miui.voip",
    )

    fun isMeetingApp(packageName: String?): Boolean = packageName != null && (packageName in packages || packageName in phonePackages)

    /**
     * Whether the button shows: a meeting app is in front, nothing is being recorded, and the user did not
     * wave the button away for this app (that lasts until another app comes to the front).
     */
    fun shouldShowChip(foreground: String?, recording: Boolean, dismissedFor: String?): Boolean =
        isMeetingApp(foreground) && !recording && foreground != dismissedFor
}
