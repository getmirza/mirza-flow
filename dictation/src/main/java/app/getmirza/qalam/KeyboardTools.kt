package app.getmirza.qalam

/**
 * The keyboard's top bar (owner, 21 Nov: "like the Samsung keyboard": settings, emoji, clipboard, and the last
 * five dictations). Plain data here; [VoiceKeyboardService] draws it.
 */
object KeyboardTools {
    enum class Panel { EMOJI, CLIPBOARD, RECENT }

    /**
     * How many copied texts the clipboard panel keeps (owner, 21 Nov: "like Samsung's, many items"). Saved on the phone
     * only, in the app's private storage; the panel has a button that clears them.
     */
    const val CLIP_ITEMS = 20

    /** How many recent dictations the panel shows before «همه‌ی دیکته‌ها» (owner, 24 Nov: the last five). */
    const val RECENT_ITEMS = 5

    /** Tapping the open panel's button closes it; any other button opens its own panel. */
    fun toggle(open: Panel?, tapped: Panel): Panel? = if (open == tapped) null else tapped

    /** The language after [current] in [languages], round and round; null when there is nothing to switch to. */
    fun nextLanguage(languages: List<String>, current: String): String? {
        if (languages.size < 2) return null
        val i = languages.indexOf(current)
        return languages[(i + 1).mod(languages.size)]
    }

    /** Common emoji, most used first; one tap types one. */
    val EMOJI: List<String> = (
        "😂 ❤️ 😍 🙏 😊 👍 😭 🥰 😘 🌹 💐 🙂 😁 😅 🤣 😉 😎 🤔 😐 😔 😢 😡 😱 🥺 😴 🤲 👏 💪 🤝 👌 ✌️ " +
            "🙌 👋 💯 🔥 ✨ 🎉 🎂 🎁 🌸 🌺 🌷 ☀️ 🌙 ⭐ ☕ 🍰 ✅ ❌ ⚠️ ❗ ❓ 💔 💙 💚 💜 🖤 🤍 🙈 😇 🤗 😋 😜 🤩 😏 " +
            "😒 🙄 😬 😤 🤦 🤷 👀 🧠 💡 📌 📎 📞 💬 🕐 🇮🇷"
        ).split(" ").filter { it.isNotBlank() }

    /** Clipboard panel list: [text] first, blank or repeated texts once, at most [CLIP_ITEMS]. */
    fun pushClip(list: List<String>, text: String?): List<String> =
        if (text == null) list else RecentDictations.push(list, text, CLIP_ITEMS)
}
