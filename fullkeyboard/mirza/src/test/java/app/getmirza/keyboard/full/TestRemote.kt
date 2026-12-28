package app.getmirza.keyboard.full

import org.json.JSONObject
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong

/**
 * Signs documents as the site does (fullkeyboard/scripts/sign-remote.py), with the tests' key: its private half is
 * `src/test/resources/remote/TEST-ONLY-p256.pem`, made for the tests and of no use anywhere else.
 */
object TestRemote {
    val KEYS = listOf(MirzaRemoteDoc.TEST_KEY)
    /** The phone of the tests: app version 19, Persian, no plan. */
    val WHO = MirzaRemoteDoc.Who("test-install", 19, "fa", false)
    private val serial = AtomicLong(1000)

    val key: PrivateKey by lazy { privateKey(javaClass.getResource("/remote/TEST-ONLY-p256.pem")!!.readText()) }

    fun privateKey(pem: String): PrivateKey =
        KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(Base64.getMimeDecoder().decode(pem.lines().filterNot { it.startsWith("-----") }.joinToString(""))))

    /** A serial above every one given before. */
    fun next() = serial.incrementAndGet()

    /** The signed text of the document [doc] with [body] (a JSON object's text, kept as it is); [more]: other header fields. */
    fun header(doc: String, body: String, serial: Long = next(), expires: String = "2099-01-01T00:00:00Z", more: String = ""): String =
        """{"doc":"$doc","serial":$serial,"issued_at":"2026-12-16T00:00:00Z","expires_at":"$expires",$more"body":$body}"""

    /** The file of the site: each of [signed] with its signature by [by]. */
    fun file(vararg signed: String, by: PrivateKey = key): String {
        val docs = signed.joinToString(",") { text ->
            val sig = Signature.getInstance("SHA256withECDSA").run { initSign(by); update(text.toByteArray(Charsets.UTF_8)); sign() }
            JSONObject().put("signed", text).put("sig", Base64.getEncoder().encodeToString(sig)).toString()
        }
        return """{"format":2,"docs":[$docs]}"""
    }

    /** [body] as the site's signed file of [doc], with a new serial; a text that is not a JSON object goes as it is. */
    fun signed(doc: String, body: String): String = if (runCatching { JSONObject(body) }.isSuccess) file(header(doc, body)) else body
}

/** A settings body as the site's signed file (a new serial every time); null stays null (no answer). */
fun signed(body: String?): String? = body?.let { TestRemote.signed(MirzaRemoteDoc.SETTINGS, it) }
