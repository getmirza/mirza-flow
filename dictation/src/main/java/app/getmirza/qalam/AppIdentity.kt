package app.getmirza.qalam

/**
 * Which app is running the shared dictation code, and which version: the full app («میرزا قلم») today, and the
 * keyboard app («کیبورد صوتی میرزا») later (docs/APP_SPLIT_PLAN_2026-11.md). The shared code cannot read the app's own
 * build settings, so each app fills this in first thing when it starts ([android.app.Application.onCreate], which
 * Android always runs before the keyboard, the bubble or a background job).
 *
 * [source] goes to the server with each request, so the server can tell the apps apart.
 */
/** An app's name for the user in both languages (a pair, so the English-coverage test sees its English). */
class AppName(val fa: String, val en: String)

object AppIdentity {
    /** The app's package; also its sign-in return link (app.getmirza.qalam:/oauth). */
    var appId: String = "app.getmirza.qalam"
    var source: String = "mirza-qalam"
    /** The app's name at the sign-in server (its OAuth client). */
    var clientId: String = "mirza-flow"
    /** Where Mirza's agent answers this app («بپرس» becomes a talk with it); empty: this build has none. */
    var agentUrl: String = ""
    /** The app's name for the user (support email), Persian and English. */
    var displayName: AppName = AppName("میرزا قلم", "Mirza Qalam")
    /** What the app does, shown next to its name where a new user reads it; null: the name says it by itself (the keyboard). */
    var tagline: AppName? = null
    var versionName: String = "unknown"
    var versionCode: Int = 0
    /** A test build: the detailed log is on by default. */
    var debug: Boolean = false
    /** "beta" for test builds: they also look for test versions at [betaUpdateUrl]. */
    var updateChannel: String = "stable"
    /** Where this app's test versions are listed. */
    var betaUpdateUrl: String = "https://getmirza.ir/app/beta/latest.json"
    /** Where this app's nightly versions are listed, read only for accounts the server names ([MirzaApi.switches]); empty: it has none. */
    var alphaUpdateUrl: String = ""
    /** The server announces a public release of this app (the full app); the keyboard app has none yet. */
    var hasPublicRelease: Boolean = true
    /** Built for a store (Cafe Bazaar, Myket): the store updates and sells; the app points to no outside purchase. */
    var storeBuild: Boolean = false
    /** The App Link host Telegram's sign-in returns to (see [TelegramSignIn]); empty until the apps are registered with Telegram. */
    var telegramLoginHost: String = ""

    /**
     * True: while the user speaks, the live text is written into the field itself (underlined, as Android shows text
     * being typed) and replaced by the cleaned text at the end (the keyboard app, owner 22 Nov, from Hamidi's
     * feedback). False: live text shows only in the keyboard's own status line.
     */
    var liveTextInField: Boolean = false
}
