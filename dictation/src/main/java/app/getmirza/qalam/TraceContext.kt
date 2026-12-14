package app.getmirza.qalam

/** The app a period was typed in: a stable category, and the package only for an allow-listed app. */
data class TraceHost(val cat: String, val pkg: String?)

/**
 * Host app classification (docs/KEYBOARD_TRACE_V2_2026-12.md, section h). A package on the allow-list gives its
 * category and its package id. Any other package gives category "other" and no package: an unknown app name never leaves.
 */
object HostApps {
    const val OTHER = "other"

    private val KNOWN: Map<String, String> = buildMap {
        listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram", "org.telegram.plus")
            .forEach { put(it, "telegram") }
        put("ir.nasim", "bale")
        put("ir.eitaa.messenger", "eitaa")
        listOf("com.whatsapp", "com.whatsapp.w4b").forEach { put(it, "whatsapp") }
        listOf(
            "com.google.android.apps.messaging", "com.samsung.android.messaging", "com.android.mms", "com.android.messaging",
        ).forEach { put(it, "sms") }
        listOf(
            "com.android.chrome", "org.mozilla.firefox", "org.mozilla.fenix", "com.sec.android.app.sbrowser", "com.opera.browser",
            "com.microsoft.emmx", "com.brave.browser", "com.kiwibrowser.browser", "com.google.android.googlequicksearchbox",
        ).forEach { put(it, "browser") }
        listOf(
            "com.google.android.keep", "com.samsung.android.app.notes", "com.microsoft.office.onenote", "md.obsidian", "notion.id",
            "com.google.android.apps.docs.editors.docs",
        ).forEach { put(it, "notes") }
        listOf("com.google.android.gm", "com.microsoft.office.outlook", "com.samsung.android.email.provider").forEach { put(it, "email") }
        listOf(
            "com.instagram.android", "com.twitter.android", "com.facebook.katana", "com.facebook.orca", "com.linkedin.android",
            "ir.resaneh1.iptv", "net.iGap",
        ).forEach { put(it, "social") }
        listOf("app.getmirza.keyboard", "app.getmirza.qalam").forEach { put(it, "mirza") }
    }

    val CATEGORIES: List<String> = (KNOWN.values.toSet() + OTHER).sorted()

    /** Every allow-listed package of [cat]. */
    fun packagesOf(cat: String): Set<String> = KNOWN.filterValues { it == cat }.keys

    fun classify(pkg: String?): TraceHost {
        val cat = pkg?.let { KNOWN[it] } ?: return TraceHost(OTHER, null)
        return TraceHost(cat, pkg)
    }
}

/** What the person's phone and keyboard settings looked like. Values are bounded forms only; see [TraceEnvRules]. */
data class TraceEnv(
    val maker: String,
    val model: String,
    val sdk: Int,
    val os: String,
    val widthDp: Int,
    val heightDp: Int,
    val densityDpi: Int,
    val locale: String,
    val build: Int,
    val settings: Map<String, Any>,
    val imes: List<String>,
)

/**
 * The allow-list of the env block. Nothing outside it is written; a value outside its form fails the whole item closed
 * (like the rest of the trace). No free text field exists: every value is a number, a boolean, or a short fixed word.
 */
object TraceEnvRules {
    sealed interface Spec
    class OneOf(val values: Set<String>) : Spec
    object Flag : Spec
    class Range(val range: IntRange) : Spec
    class Pattern(val re: Regex) : Spec

    val SETTINGS: Map<String, Spec> = mapOf(
        "layout" to OneOf(setOf("persian_full", "persian_split")),
        "theme" to OneOf(setOf("phone", "light", "dark")),
        "dark" to Flag,
        "digits" to OneOf(setOf("persian", "latin", "auto")),
        "key_font" to Range(50..200),
        "height" to Range(50..200),
        "number_row" to Flag,
        "borders" to Flag,
        "vibrate_ms" to Range(0..500),
        "sound" to Flag,
        "offline_model" to Flag,
        "langs" to Pattern(Regex("(ar|en|fa)(-(ar|en|fa)){0,2}")),
        "suggestions" to Flag,
        "swipe" to Flag,
    )

    val MAKER_RE = Regex("[a-z0-9][a-z0-9 _.-]{0,23}")
    val MODEL_RE = Regex("[A-Za-z0-9][A-Za-z0-9 _.+-]{0,39}")
    val OS_RE = Regex("[A-Za-z0-9.]{1,12}")
    val LOCALE_RE = Regex("[a-z]{2,3}(-[A-Za-z0-9]{2,8}){0,2}")
    val PKG_RE = Regex("[a-z][a-z0-9_]*(\\.[A-Za-z0-9_]+){1,6}")
    const val MAX_IMES = 8
    const val MAX_PKG_LEN = 100

    fun settingOk(key: String, value: Any): Boolean = when (val spec = SETTINGS[key]) {
        null -> false
        is Flag -> value is Boolean
        is OneOf -> value is String && value in spec.values
        is Range -> value is Int && value in spec.range
        is Pattern -> value is String && spec.re.matches(value)
    }

    /** Reduces raw device values to the allowed forms; a value that does not fit is dropped, not sent. */
    fun clean(raw: TraceEnv): TraceEnv = raw.copy(
        maker = raw.maker.lowercase().trim().let { if (MAKER_RE.matches(it)) it else "unknown" },
        model = raw.model.trim().let { if (MODEL_RE.matches(it)) it else "unknown" },
        os = raw.os.let { if (OS_RE.matches(it)) it else "0" },
        locale = raw.locale.let { if (LOCALE_RE.matches(it)) it else "und" },
        settings = raw.settings.filter { (k, v) -> settingOk(k, v) },
        imes = raw.imes.filter { it.length <= MAX_PKG_LEN && PKG_RE.matches(it) }.distinct().sorted().take(MAX_IMES),
    )

    fun valid(env: TraceEnv): Boolean =
        MAKER_RE.matches(env.maker) && MODEL_RE.matches(env.model) && OS_RE.matches(env.os) && LOCALE_RE.matches(env.locale) &&
            env.sdk in 1..99 && env.widthDp in 0..5000 && env.heightDp in 0..5000 && env.densityDpi in 0..1000 && env.build in 0..9_999_999 &&
            env.settings.all { (k, v) -> settingOk(k, v) } &&
            env.imes.size <= MAX_IMES && env.imes.all { it.length <= MAX_PKG_LEN && PKG_RE.matches(it) }
}
