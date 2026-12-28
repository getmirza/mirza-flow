package app.getmirza.qalam

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.io.IOException
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.UnrecoverableKeyException
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.Date
import kotlin.math.abs

/** Where this install's proof key (P-256) lives. On a phone: [AndroidDpopKeys]. */
interface DpopKeys {
    /** The install's key, made at the first call. Throws [DpopKeyLost] when the key that was made is gone for good, anything else when it cannot be read now. */
    fun key(): KeyPair

    /** Sign-out, or a lost key: the key is deleted; the next [key] makes a new one. */
    fun delete()
}

/** The install's key was made and is no longer there, or can never be used again. */
class DpopKeyLost : Exception()

/**
 * Proofs for the sign-in server's token endpoint (RFC 9449, DPoP). The server binds the refresh token to the key that
 * signs them, so it need not replace the token at each renewal — a lost answer then loses nothing (owner, 22 Dec 2026).
 * A server without DPoP ignores the header. Access tokens stay Bearer: no other request carries a proof.
 *
 * Events, none with any content: `auth_dpop_proof_failed` (the key would not sign), `auth_dpop_key_fallback`
 * ([AndroidDpopKeys]), and from [AuthManager] `auth_dpop_retry` and `auth_dpop_proof_refused`.
 */
class Dpop(
    private val keys: DpopKeys,
    private val prefs: Prefs,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
    /** Counts one of the events above; never throws. */
    val event: (String, Map<String, Any?>) -> Unit = { name, props -> runCatching { Monitoring.event(name, props) } },
) {
    /**
     * The `DPoP` header for one request. A key that will not sign is tried three times (a busy Keystore answers the
     * next time); if it still will not, this throws and the key is kept: the session may be bound to it, and a new key
     * would sign the person out for a failure that passes. Only a key that is gone for good is replaced; the server
     * then refuses the new key if the token was bound to the old one, and that is the ordinary sign-out. No token
     * request goes out without a proof.
     */
    fun proof(method: String, url: String): String {
        var failure: Exception? = null
        for (attempt in 0 until TRIES) {
            if (attempt > 0) runCatching { pause(200L * attempt) }
            try {
                return signed(keys.key(), method, url)
            } catch (e: Exception) {
                failure = e
                if (gone(e)) break
            }
        }
        // Only the kind of failure is told: a message could name the key.
        event("auth_dpop_proof_failed", mapOf("why" to failure?.javaClass?.simpleName))
        try {
            if (failure != null && gone(failure)) {
                keys.delete()
                return signed(keys.key(), method, url)
            }
        } catch (e: Exception) {
            failure = e
        }
        throw IOException("no proof for the sign-in server (${failure?.javaClass?.simpleName})")
    }

    private fun gone(e: Exception) =
        e is DpopKeyLost || e is UnrecoverableKeyException || e is KeyPermanentlyInvalidatedException

    /**
     * What an answer of the token endpoint says about the next proof: the server's clock ([date]) and its [nonce].
     * Returns "nonce" or "clock" when the next proof will differ because of it, else null.
     */
    fun heard(date: Date?, nonce: String?): String? {
        var changed: String? = null
        if (date != null) {
            val offset = date.time / 1000 - now() / 1000
            // Small differences are the trip's time, not the clock: the phone's own time is kept.
            if (abs(offset - prefs.dpopClockOffset) > CLOCK_STEP_SECONDS) {
                prefs.dpopClockOffset = if (abs(offset) > CLOCK_STEP_SECONDS) offset else 0
                changed = "clock"
            }
        }
        if (!nonce.isNullOrEmpty() && nonce != prefs.dpopNonce) {
            prefs.dpopNonce = nonce
            changed = "nonce"
        }
        return changed
    }

    /** Sign-out: the key goes, and the nonce with it. */
    fun forget() {
        runCatching { keys.delete() }
        prefs.dpopNonce = ""
    }

    private fun signed(pair: KeyPair, method: String, url: String): String {
        val public = pair.public as ECPublicKey
        val header = JSONObject().put("typ", "dpop+jwt").put("alg", "ES256").put(
            "jwk",
            JSONObject().put("kty", "EC").put("crv", "P-256").put("x", b64(coordinate(public.w.affineX))).put("y", b64(coordinate(public.w.affineY))),
        )
        val claims = JSONObject()
            .put("jti", b64(ByteArray(16).also { RANDOM.nextBytes(it) }))
            .put("htm", method)
            .put("htu", url)
            .put("iat", now() / 1000 + prefs.dpopClockOffset)
        prefs.dpopNonce.takeIf { it.isNotEmpty() }?.let { claims.put("nonce", it) }
        val input = b64(header.toString().toByteArray()) + "." + b64(claims.toString().toByteArray())
        val der = Signature.getInstance("SHA256withECDSA").run {
            initSign(pair.private)
            update(input.toByteArray(Charsets.US_ASCII))
            sign()
        }
        return input + "." + b64(joseSignature(der))
    }

    private companion object {
        const val TRIES = 3
        const val CLOCK_STEP_SECONDS = 10L
        val RANDOM = SecureRandom()

        fun b64(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

        /** A P-256 coordinate as exactly 32 bytes (RFC 7518, 6.2.1.2). */
        fun coordinate(n: BigInteger): ByteArray {
            val raw = n.toByteArray()
            val out = ByteArray(32)
            val length = minOf(raw.size, 32)
            System.arraycopy(raw, raw.size - length, out, 32 - length, length)
            return out
        }
    }
}

/** Java's ECDSA signature (DER: a sequence of two integers) as JOSE wants it: r then s, 32 bytes each (RFC 7518, 3.4). */
internal fun joseSignature(der: ByteArray): ByteArray {
    var at = 2 // P-256: the sequence's length is one byte
    val out = ByteArray(64)
    for (part in 0..1) {
        require(der[at].toInt() == 0x02) { "not a signature" }
        var length = der[at + 1].toInt() and 0xFF
        var from = at + 2
        at = from + length
        while (length > 32 && der[from].toInt() == 0) { from++; length-- }
        require(length <= 32) { "not a P-256 signature" }
        System.arraycopy(der, from, out, part * 32 + 32 - length, length)
    }
    return out
}

/**
 * The proof key on a phone: made in the Android Keystore, where it cannot be read out. Only when the Keystore will not
 * make or use one, a key kept in the app's own settings (as the refresh token is) takes its place, and
 * `auth_dpop_key_fallback` counts it. One key per install; every [AuthManager] of the app shares it.
 */
class AndroidDpopKeys(
    private val prefs: Prefs,
    private val event: (String, Map<String, Any?>) -> Unit = { name, props -> runCatching { Monitoring.event(name, props) } },
) : DpopKeys {
    override fun key(): KeyPair = synchronized(LOCK) {
        software()?.let { return it }
        // A key that was made must be read: making another here would unbind the session from the first.
        if (prefs.dpopKeyInKeystore) return fromKeystore()
        try {
            // A Keystore may make a key it then cannot sign with: the key is tried once before the session depends on it.
            makeInKeystore().also {
                Signature.getInstance("SHA256withECDSA").run { initSign(it.private); update(1); sign() }
                prefs.dpopKeyInKeystore = true
            }
        } catch (e: Exception) {
            makeSoftware(e.javaClass.simpleName)
        }
    }

    override fun delete() = synchronized(LOCK) {
        prefs.dpopSoftwareKey = ""
        prefs.dpopKeyInKeystore = false
        runCatching { KeyStore.getInstance(STORE).apply { load(null) }.deleteEntry(ALIAS) }
        Unit
    }

    private fun fromKeystore(): KeyPair {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        // No entry under the name: the Keystore was emptied. A Keystore that cannot be reached throws something else.
        val private = store.getKey(ALIAS, null) as? PrivateKey ?: throw DpopKeyLost()
        return KeyPair(store.getCertificate(ALIAS).publicKey, private)
    }

    private fun makeInKeystore(): KeyPair =
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE).apply {
            initialize(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .build(),
            )
        }.generateKeyPair()

    private fun software(): KeyPair? {
        val saved = prefs.dpopSoftwareKey.takeIf { it.isNotEmpty() } ?: return null
        val factory = KeyFactory.getInstance("EC")
        val decoder = Base64.getDecoder()
        return try {
            KeyPair(
                factory.generatePublic(X509EncodedKeySpec(decoder.decode(saved.substringAfter('.')))),
                factory.generatePrivate(PKCS8EncodedKeySpec(decoder.decode(saved.substringBefore('.')))),
            )
        } catch (e: Exception) {
            throw DpopKeyLost() // a damaged saved key reads the same every time
        }
    }

    private fun makeSoftware(why: String): KeyPair {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val encoder = Base64.getEncoder()
        prefs.dpopSoftwareKey = encoder.encodeToString(pair.private.encoded) + "." + encoder.encodeToString(pair.public.encoded)
        event("auth_dpop_key_fallback", mapOf("why" to why))
        return pair
    }

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val ALIAS = "mirza_dpop"
        /** One for the app: its many [AuthManager]s must not each make a key. */
        val LOCK = Any()
    }
}
