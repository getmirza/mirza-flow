package app.getmirza.keyboard.full

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the «میرزا» row shows, as data (owner, 20 Dec 2026: the AI part is updated over the air): the labels, the order of
 * the chips, the choices behind «لحن», «مثل خودم» and the languages «ترجمه» may offer. It is a content pack
 * ([MirzaPackKind.AI_ROW]): a strict JSON document, good as a whole or not used, with the built-in copy
 * (`ai_row.json`, equal to [DEFAULT]) as the way back. The server stays the judge of a style: an unknown one is refused
 * there (422) and the row says so; this file only decides what the row offers. «مرتب کن» keeps its place; only its label is data.
 */
class MirzaAiRow(
    val tidyFa: String,
    val tidyEn: String,
    val chips: List<Chip>,
    val tones: List<MirzaRewrite>,
    /** «مثل خودم», or null when the row does not offer it. */
    val own: MirzaRewrite?,
    /** The languages «ترجمه» may offer, in the order it falls back to them; null = the built-in ones. */
    val languages: List<MirzaTranslateTargets.Target>?,
) {
    enum class Kind { TONE, TRANSLATE, STYLE, WRITER }

    /** One chip of the row: [rewrite] is its style (only for [Kind.STYLE]). */
    class Chip(
        val kind: Kind,
        val fa: String,
        val en: String,
        val icon: String,
        val rewrite: MirzaRewrite?,
        /** The kinds a [Kind.WRITER] chip offers (code, labels); the server's `write_kind` values. */
        val options: List<MirzaTranslateTargets.Target> = emptyList(),
    )

    companion object {
        const val ASSET = "ai_row.json"
        const val MAX_CHIPS = 4
        const val MAX_TONES = 5
        const val MAX_LABEL = 20
        const val MAX_LANGUAGES = 30

        /** The text kinds of «نویسنده»: the server's `write_kind` values. */
        val WRITER_KINDS = listOf(
            MirzaTranslateTargets.Target("message", "پیام", "Message", "chat"),
            MirzaTranslateTargets.Target("email", "ایمیل", "Email", "mail"),
            MirzaTranslateTargets.Target("post", "پست", "Post", "post"),
            MirzaTranslateTargets.Target("reply", "پاسخ", "Reply", "reply"),
            MirzaTranslateTargets.Target("quote", "مستند", "Quote", "quote"),
        )

        /** The icon names a document may use; each has a drawable in the top bar. */
        val ICONS = setOf("text", "emoji", "minus", "refresh", "pencil", "globe", "chat", "user", "check", "mail", "post", "reply", "quote")

        private val WIRE = Regex("[a-z][a-z_]{0,23}")
        private val LANG = Regex("[a-z]{2,3}")
        /** Styles the row never sends as a plain style: the server's own, and the ones the app sends by itself. */
        private val WRITE_CODES = setOf("message", "email", "post", "reply", "quote")
        private val RESERVED = setOf("own", "tidy", "translate", "english")

        val DEFAULT = MirzaAiRow(
            tidyFa = "مرتب کن",
            tidyEn = "Tidy",
            chips = listOf(
                Chip(Kind.TONE, "لحن", "Tone", "chat", null),
                Chip(Kind.TRANSLATE, MirzaRewrite.ENGLISH.fa, MirzaRewrite.ENGLISH.en, "globe", MirzaRewrite.ENGLISH),
                Chip(Kind.STYLE, MirzaRewrite.PROOFREAD.fa, MirzaRewrite.PROOFREAD.en, "check", MirzaRewrite.PROOFREAD),
                Chip(Kind.WRITER, MirzaRewrite.WRITE.fa, MirzaRewrite.WRITE.en, "text", MirzaRewrite.WRITE, WRITER_KINDS),
            ),
            tones = listOf(MirzaRewrite.FORMAL, MirzaRewrite.FRIENDLY, MirzaRewrite.SHORTER, MirzaRewrite.REGISTER),
            own = MirzaRewrite.OWN,
            languages = null,
        )

        @Volatile
        var current: MirzaAiRow = DEFAULT
            private set

        /** Called (on the reader's thread) when a document other than the one in use was read. */
        @Volatile
        var onChange: (() -> Unit)? = null

        /** Reads the pack (or the built-in copy) off the main thread; a document that does not parse is dropped. */
        fun install(context: Context) {
            val app = context.applicationContext
            Thread({
                MirzaPacks.load(app, MirzaPackKind.AI_ROW) { text ->
                    val row = parse(text) ?: error("ai row")
                    if (row.signature() != current.signature()) { current = row; onChange?.invoke() }
                }
            }, "mirza-airow").start()
        }

        /** The row a document describes, or null when anything in it is wrong (a document is good as a whole or not used). */
        fun parse(text: String): MirzaAiRow? = runCatching { parseOrThrow(JSONObject(text)) }.getOrNull()

        private fun parseOrThrow(doc: JSONObject): MirzaAiRow {
            require(doc.getInt("version") == 1)
            fun label(o: JSONObject, key: String): String = o.getString(key).also { require(it.isNotBlank() && it.length <= MAX_LABEL && it.none(Char::isISOControl)) }
            fun icon(o: JSONObject): String = o.getString("icon").also { require(it in ICONS) }
            fun style(o: JSONObject): MirzaRewrite {
                val id = o.getString("id")
                val wire = o.getString("wire")
                require(WIRE.matches(id) && WIRE.matches(wire) && wire !in RESERVED && id !in RESERVED)
                return MirzaRewrite(id, wire, label(o, "fa"), label(o, "en"), o.optBoolean("restore", true), icon(o))
            }
            val tidy = doc.getJSONObject("tidy")
            val chips = doc.getJSONArray("chips").objects().map { o ->
                when (o.getString("kind")) {
                    "tone" -> Chip(Kind.TONE, label(o, "fa"), label(o, "en"), icon(o), null)
                    "translate" -> Chip(Kind.TRANSLATE, label(o, "fa"), label(o, "en"), icon(o), MirzaRewrite.ENGLISH)
                    "writer" -> Chip(
                        Kind.WRITER, label(o, "fa"), label(o, "en"), icon(o), MirzaRewrite.WRITE,
                        o.getJSONArray("options").objects().map {
                            val code = it.getString("code")
                            require(code in WRITE_CODES)
                            MirzaTranslateTargets.Target(code, label(it, "fa"), label(it, "en"), it.optString("icon", "globe").also { ic -> require(ic in ICONS) })
                        }.also { require(it.size in 1..MirzaTranslateTargets.MAX && it.map { t -> t.code }.toSet().size == it.size) },
                    )
                    "style" -> style(o).let { Chip(Kind.STYLE, label(o, "fa"), label(o, "en"), it.icon, it) }
                    else -> error("chip kind")
                }
            }
            require(chips.size in 1..MAX_CHIPS && chips.count { it.kind == Kind.TONE } <= 1 && chips.count { it.kind == Kind.TRANSLATE } <= 1 && chips.count { it.kind == Kind.WRITER } <= 1)
            require(chips.mapNotNull { it.rewrite?.id }.let { it.size == it.toSet().size })
            val tones = doc.getJSONArray("tones").objects().map(::style)
            require(tones.size <= MAX_TONES && tones.map { it.id }.let { it.size == it.toSet().size })
            require((chips.any { it.kind == Kind.TONE }) == tones.isNotEmpty())
            val own = doc.optJSONObject("own")?.let {
                MirzaRewrite("own", "own", label(it, "fa"), label(it, "en"), true, icon(it))
            }
            require(own == null || tones.isNotEmpty())
            val languages = doc.optJSONArray("languages")?.objects()?.map {
                val code = it.getString("code")
                require(LANG.matches(code))
                MirzaTranslateTargets.Target(code, label(it, "fa"), label(it, "en"))
            }
            require(languages == null || (languages.size in 1..MAX_LANGUAGES && languages.map { it.code }.let { c -> c.size == c.toSet().size }))
            return MirzaAiRow(label(tidy, "fa"), label(tidy, "en"), chips, tones, own, languages)
        }

        private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
    }

    /** Two rows with the same signature look and act the same. */
    internal fun signature(): String = buildString {
        append(tidyFa).append('|').append(tidyEn)
        for (c in chips) append('|').append(c.kind).append(c.fa).append(c.en).append(c.icon).append(c.rewrite?.wire).append(c.options.joinToString { it.code + it.fa + it.en })
        for (t in tones) append('|').append(t.id).append(t.wire).append(t.fa).append(t.en).append(t.icon).append(t.wordRestore)
        append('|').append(own?.fa).append(own?.en).append(own?.icon).append('|').append(languages?.joinToString { it.code + it.fa + it.en })
    }
}
