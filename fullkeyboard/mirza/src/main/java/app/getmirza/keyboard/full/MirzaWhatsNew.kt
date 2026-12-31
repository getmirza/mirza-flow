package app.getmirza.keyboard.full

import android.content.Context

/** «تازه‌ها» (owner and a user, 31 Dec 2026): what each version brought, from keyboard/CHANGELOG.md packed in the APK. */
object MirzaWhatsNew {
    const val ASSET = "whats_new.md"
    val TITLE: String get() = app.getmirza.qalam.tr("تازه‌ها", "What's new")

    class Version(val name: String, val label: String, val lines: List<String>)

    private val HEADING = Regex("""^## .*?([۰-۹]+(?:\.[۰-۹]+)+)\s*\(v(\d+(?:\.\d+)+)\)""")

    /** The versions from [OLDEST] up to the [running] one, newest first; the build-file line is not for the reader. */
    fun parse(text: String, running: String): List<Version> {
        val installed = numbers(running.substringBefore('-'))
        val out = mutableListOf<Version>()
        var lines: MutableList<String>? = null
        for (line in text.lineSequence()) {
            if (line.startsWith("## ")) {
                lines = null
                val (label, name) = HEADING.find(line)?.destructured ?: continue
                if (newer(numbers(name), installed) || newer(numbers(OLDEST), numbers(name))) continue
                lines = mutableListOf<String>().also { out.add(Version(name, label, it)) }
            } else if (line.startsWith("- ") && !line.contains("فایل بیلد")) {
                lines?.add(line.removePrefix("- ").replace("**", "").replace("`", "").trim())
            }
        }
        return out.filter { it.lines.isNotEmpty() }
    }

    fun read(context: Context, running: String): List<Version> =
        runCatching { context.assets.open(ASSET).bufferedReader().use { parse(it.readText(), running) } }.getOrDefault(emptyList())

    /** Older entries are of the floating-button days and no longer describe this keyboard. */
    private const val OLDEST = "1.2"

    private fun numbers(version: String): List<Int> = version.split('.').map { it.toIntOrNull() ?: 0 }

    private fun newer(a: List<Int>, b: List<Int>): Boolean {
        for (i in 0 until maxOf(a.size, b.size)) {
            val d = (a.getOrNull(i) ?: 0) - (b.getOrNull(i) ?: 0)
            if (d != 0) return d > 0
        }
        return false
    }
}
