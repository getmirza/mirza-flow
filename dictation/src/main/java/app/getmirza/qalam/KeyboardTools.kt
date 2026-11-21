package app.getmirza.qalam

/**
 * The keyboard's top bar (owner, 21 Nov: "like the Samsung keyboard": settings, emoji, clipboard, and the last
 * five dictations). Plain data here; [FlowKeyboardService] draws it.
 */
object KeyboardTools {
    enum class Panel { EMOJI, CLIPBOARD, RECENT }

    /** How many recent dictations the bar shows (owner, 21 Nov). */
    const val RECENT_ITEMS = 5

    /** How many copied texts the clipboard panel keeps while the keyboard runs; memory only, never saved. */
    const val CLIP_ITEMS = 5

    /** Tapping the open panel's button closes it; any other button opens its own panel. */
    fun toggle(open: Panel?, tapped: Panel): Panel? = if (open == tapped) null else tapped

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
