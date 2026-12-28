package app.getmirza.keyboard.full

import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.time.Instant
import java.util.Base64

/**
 * A signed document from the site (keyboard/REMOTE_CONFIG.md): the remote settings, the pack manifest, the kill list.
 * The file:
 *
 *     {"format": 2, "docs": [{"signed": "<JSON text>", "sig": "<base64>"}, ...]}
 *
 * `sig` is an ECDSA P-256 signature (SHA256withECDSA, DER) over the exact UTF-8 bytes of the string `signed`; the
 * signed text is parsed only after its signature held, and nothing is written again before the check, so the signer
 * (fullkeyboard/scripts/sign-remote.py) and the phone never have to agree on how JSON is written. The signed text:
 *
 *     {"doc": "settings", "serial": 1765900000, "issued_at": "...Z", "expires_at": "...Z",
 *      "app": {"min_code": 160, "max_code": null}, "rollout": {"percent": 10, "salt": "x"},
 *      "variants": {"a": 50, "b": 50}, "when": {"lang": "fa", "plan": "any"}, "body": {...}}
 *
 * The phone takes the first entry of `docs` that is for it, so a new document for a share of the installs can stand
 * before the one everybody else keeps. Plain Kotlin: MirzaRemoteDocTest.
 */
object MirzaRemoteDoc {
    const val FORMAT = 2
    const val MAX_DOCS = 8
    const val MAX_SERIAL = 1L shl 53
    const val SETTINGS = "settings"
    const val PACKS = "packs"
    const val KILL = "kill"

    /**
     * The keys whose signature this app takes (X.509 SubjectPublicKeyInfo, base64): the one in use and a spare, so the
     * key can be changed without a new app version. Their private halves are never on the web server
     * (`~/.mirza/signing/remote-p256.pem` and `remote-p256-spare.pem` on the signing host).
     */
    val KEYS = listOf(
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEbdWCinvEifk+FIYJtfWfIdWd+9BAE4r8PoeNku6keZwkftuJlwD1SyGBPFqosOxN668RBZJUMq/DE3RtrZX54w==",
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAET+AU3KQed8XcmKNa3h79/eGN2SeAOKmECvM7KLR+NgUX54ekNVAC4YzFmDVkDXc1Y9oDd1WyxGorb+QjLZNdUw==",
    )

    /**
     * The key of the tests (its private half is in the repository: src/test/resources/remote/TEST-ONLY-p256.pem).
     * Taken only by a debug build that reads a test address ([MirzaPacks.TEST_URL_FILE]); never by a release build.
     */
    const val TEST_KEY = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEp+4P6tnotbWtNMjWscp2W5ZyaQUUqlf4w72EBMMCTB1zB7UcsSBeD91wjOTBQns7woa0VGE2rprh55Ad+r3nGw=="

    /** The phone a document is opened for. [install] never leaves the phone: it only picks the rollout share. */
    class Who(val install: String, val code: Int, val lang: String, val paid: Boolean)

    class Opened(val serial: Long, val variant: String, val body: JSONObject)

    /** [doc] is set for [OK] and [SAME] only. */
    class Verdict(val reason: String, val doc: Opened? = null) {
        /** The file is bad or old (reported), not merely meant for other phones. */
        val refused get() = reason in REFUSALS
    }

    const val OK = "ok"
    /** The serial the phone already has: nothing new. */
    const val SAME = "same"
    const val MALFORMED = "malformed"
    const val SIGNATURE = "signature"
    const val WRONG_DOC = "doc"
    const val EXPIRED = "expired"
    const val STALE = "stale"
    const val APP = "app"
    const val WHEN = "when"
    const val ROLLOUT = "rollout"
    private val REFUSALS = setOf(MALFORMED, SIGNATURE, WRONG_DOC, EXPIRED, STALE)

    private val variantName = Regex("^[a-z0-9_]{1,16}$")

    /** 0..99, the same for one install and one salt at every look. */
    fun bucket(install: String, salt: String): Int {
        val d = MessageDigest.getInstance("SHA-256").digest("$install\n$salt".toByteArray(Charsets.UTF_8))
        val n = ((d[0].toLong() and 0xff) shl 24) or ((d[1].toLong() and 0xff) shl 16) or ((d[2].toLong() and 0xff) shl 8) or (d[3].toLong() and 0xff)
        return (n % 100).toInt()
    }

    private class Header(
        val serial: Long, val expires: Long, val minCode: Int, val maxCode: Int, val percent: Int, val salt: String,
        val variants: Map<String, Int>, val whenKnown: Boolean, val lang: String, val plan: String, val body: JSONObject,
    )

    /**
     * Opens the file [text] as the document [name] for [who]. Every entry's signature (by one of [keys]) and header
     * must be good, or the whole file is refused. Then the first entry that is not expired at [now], is for this app
     * version, language, plan and rollout share, and whose serial is not below [have] is the document: [OK], or [SAME]
     * when the phone already has that serial. No such entry: the first entry's reason.
     */
    fun open(text: String, name: String, keys: List<String>, who: Who, now: Long, have: Long): Verdict {
        val docs = runCatching { JSONObject(text).takeIf { it.opt("format") == FORMAT }?.opt("docs") as? JSONArray }.getOrNull()
            ?: return Verdict(MALFORMED)
        if (docs.length() !in 1..MAX_DOCS) return Verdict(MALFORMED)
        val public = keys.mapNotNull(::key)
        val headers = ArrayList<Header>()
        for (i in 0 until docs.length()) {
            val d = docs.opt(i) as? JSONObject ?: return Verdict(MALFORMED)
            val signed = d.opt("signed") as? String ?: return Verdict(MALFORMED)
            val sig = (d.opt("sig") as? String)?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() } ?: return Verdict(MALFORMED)
            val data = signed.toByteArray(Charsets.UTF_8)
            if (public.none { verify(it, data, sig) }) return Verdict(SIGNATURE)
            val json = runCatching { JSONObject(signed) }.getOrNull() ?: return Verdict(MALFORMED)
            if (json.opt("doc") != name) return Verdict(WRONG_DOC)
            headers += runCatching { header(json) }.getOrNull() ?: return Verdict(MALFORMED)
        }
        var first: String? = null
        for (h in headers) {
            val why = when {
                h.expires <= now -> EXPIRED
                who.code !in h.minCode..h.maxCode -> APP
                !h.whenKnown || h.lang !in setOf("any", who.lang) || h.plan !in setOf("any", if (who.paid) "paid" else "free") -> WHEN
                bucket(who.install, h.salt) >= h.percent -> ROLLOUT
                h.serial < have -> STALE
                else -> return Verdict(if (h.serial == have) SAME else OK, Opened(h.serial, variant(h, who.install), h.body))
            }
            if (first == null) first = why
        }
        return Verdict(first!!)
    }

    /** The header of a signed text; throws when a field is missing or of the wrong type or range. */
    private fun header(json: JSONObject): Header {
        fun JSONObject.whole(key: String, range: LongRange): Long =
            when (val v = get(key)) { is Int -> v.toLong(); is Long -> v; else -> error(key) }.also { check(it in range) { key } }
        fun JSONObject.part(key: String): JSONObject? = if (has(key)) get(key) as JSONObject else null
        val codes = 0L..Int.MAX_VALUE
        Instant.parse(json.get("issued_at") as String)
        val app = json.part("app")
        val rollout = json.part("rollout")
        val variants = json.part("variants")?.let { v -> v.keys().asSequence().associateWith { v.whole(it, 0L..100).toInt() } }.orEmpty()
        check(variants.size <= 8 && variants.keys.all(variantName::matches) && (variants.isEmpty() || variants.values.sum() == 100))
        val on = json.part("when")
        // A condition this app does not know is never met: an older app does not take a document meant for others.
        val known = on == null || on.keys().asSequence().all { it == "lang" || it == "plan" }
        return Header(
            serial = json.whole("serial", 1..MAX_SERIAL),
            expires = Instant.parse(json.get("expires_at") as String).toEpochMilli(),
            minCode = if (app?.has("min_code") == true) app.whole("min_code", codes).toInt() else 0,
            maxCode = if (app?.has("max_code") == true && !app.isNull("max_code")) app.whole("max_code", codes).toInt() else Int.MAX_VALUE,
            percent = rollout?.whole("percent", 0L..100)?.toInt() ?: 100,
            salt = if (rollout?.has("salt") == true) rollout.get("salt") as String else "",
            variants = variants,
            whenKnown = known,
            lang = if (on?.has("lang") == true) on.get("lang") as String else "any",
            plan = if (on?.has("plan") == true) on.get("plan") as String else "any",
            body = json.get("body") as JSONObject,
        )
    }

    /** The install's group of an A/B test: by the names' order and shares, steady for one install and salt; "" without one. */
    private fun variant(h: Header, install: String): String {
        val at = bucket(install, h.salt + "/variant")
        var upTo = 0
        for (name in h.variants.keys.sorted()) {
            upTo += h.variants.getValue(name)
            if (at < upTo) return name
        }
        return ""
    }

    private fun key(base64: String): PublicKey? = runCatching {
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(base64)))
    }.getOrNull()

    private fun verify(key: PublicKey, data: ByteArray, sig: ByteArray): Boolean = runCatching {
        Signature.getInstance("SHA256withECDSA").run { initVerify(key); update(data); verify(sig) }
    }.getOrDefault(false)
}
