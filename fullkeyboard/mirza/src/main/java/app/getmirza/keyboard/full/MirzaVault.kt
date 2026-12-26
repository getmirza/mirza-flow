package app.getmirza.keyboard.full

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * What the person agreed to keep for next time (owner, 26 Dec 2026): their e-mail, mobile and national code, and one
 * sign-in per app. Encrypted with a key that stays in the phone's keystore; never sent, synced, logged or backed up.
 * A sign-in belongs to an app and its signing certificate, so another app under the same name gets nothing. Browsers
 * get no sign-in at all: the keyboard cannot see which page asks.
 */
object MirzaVault {
    enum class Kind { EMAIL, MOBILE, NATIONAL }

    data class Login(val user: String, val password: String, val signer: String)

    interface Seal {
        fun seal(plain: ByteArray): ByteArray
        fun open(sealed: ByteArray): ByteArray
    }

    /** Tests put a plain one here: there is no phone keystore on the JVM. */
    var seal: Seal = KeystoreSeal
    /** Told after something was kept: the account copy, when there is one, follows ([MirzaVaultBackup]). */
    var onKept: (Context) -> Unit = { MirzaVaultBackup.changed(it) }

    /** Where the account copy is made from, on this phone only: its key, never the recovery phrase. */
    /** [phrase] stays on this phone (sealed with the rest) so it can be shown again after the lock; [seen]: it was. */
    data class Backup(val key: ByteArray, val salt: ByteArray, val account: String, val dirty: Boolean, val phrase: String = "", val seen: Boolean = false)

    private const val FILE = "mirza_vault"
    private const val MAX_VALUES = 3

    private val EMAIL = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val MOBILE = Regex("(?:\\+98|0098|0)9\\d{9}")
    private val NATIONAL_HINT = Regex("کد\\s*‌?\\s*ملی|national\\s*(?:code|id)", RegexOption.IGNORE_CASE)

    private val NAME_HINT = Regex("user\\s*name|user\\s*id|\\blogin\\b|نام\\s*‌?\\s*کاربری", RegexOption.IGNORE_CASE)

    fun isNameField(hint: CharSequence?) = hint != null && NAME_HINT.containsMatchIn(hint)

    fun isNationalField(hint: CharSequence?) = hint != null && NATIONAL_HINT.containsMatchIn(hint)

    /** What [text], a whole field, is: an e-mail address, a mobile number or a national code; else null. */
    fun kindOf(text: String): Kind? {
        val t = Digits.toLatin(text.trim())
        return when {
            EMAIL.matches(t) -> Kind.EMAIL
            MOBILE.matches(t) -> Kind.MOBILE
            isNationalCode(t) -> Kind.NATIONAL
            else -> null
        }
    }

    private fun isNationalCode(t: String): Boolean {
        if (t.length != 10 || !t.all { it in '0'..'9' } || t.toSet().size == 1) return false
        val rest = (0 until 9).sumOf { (t[it] - '0') * (10 - it) } % 11
        return (t[9] - '0') == if (rest < 2) rest else 11 - rest
    }

    fun values(context: Context, kind: Kind): List<String> {
        val list = read(context)?.optJSONArray(kind.name) ?: return emptyList()
        return (0 until list.length()).map { list.getString(it) }
    }

    fun keep(context: Context, kind: Kind, value: String): Boolean = change(context) { all ->
        val v = Digits.toLatin(value.trim())
        all.put(kind.name, JSONArray((listOf(v) + values(context, kind).filter { it != v }).take(MAX_VALUES)))
    }.also { if (it) onKept(context) }

    /** The sign-in kept for [app], only if the app of that name is still signed by the same certificate. */
    fun login(context: Context, app: String): Login? {
        val kept = read(context)?.optJSONObject("logins")?.optJSONObject(app) ?: return null
        val signer = signer(context, app) ?: return null
        if (kept.optString("signer") != signer) return null
        return Login(kept.optString("user"), kept.optString("password"), signer)
    }

    fun keepLogin(context: Context, app: String, user: String, password: String): Boolean {
        val signer = signer(context, app) ?: return false
        return change(context) { all ->
            val logins = all.optJSONObject("logins") ?: JSONObject()
            logins.put(app, JSONObject().put("user", user).put("password", password).put("signer", signer).put("at", System.currentTimeMillis()))
            all.put("logins", logins)
        }.also { if (it) onKept(context) }
    }

    /** What the account copy holds: everything kept, without this phone's backup key. Null when it cannot be opened. */
    fun content(context: Context): JSONObject? = read(context)?.apply { remove("backup") }

    /** Takes in what another phone kept: what is here wins, what is only there is added. */
    fun merge(context: Context, other: JSONObject): Boolean = change(context) { all ->
        for (kind in Kind.entries) {
            val here = values(context, kind)
            val there = other.optJSONArray(kind.name)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
            val both = (here + there).distinct().take(MAX_VALUES)
            if (both.isNotEmpty()) all.put(kind.name, JSONArray(both))
        }
        val logins = all.optJSONObject("logins") ?: JSONObject()
        other.optJSONObject("logins")?.let { there ->
            // The newer sign-in wins: a password changed on another phone is not replaced by the old one.
            for (app in there.keys()) {
                val theirs = there.getJSONObject(app)
                if (!logins.has(app) || theirs.optLong("at") > logins.getJSONObject(app).optLong("at")) logins.put(app, theirs)
            }
        }
        if (logins.length() > 0) all.put("logins", logins)
    }

    fun backup(context: Context): Backup? {
        val kept = read(context)?.optJSONObject("backup") ?: return null
        return runCatching {
            Backup(
                Base64.getDecoder().decode(kept.getString("key")), Base64.getDecoder().decode(kept.getString("salt")),
                kept.getString("account"), kept.optBoolean("dirty"), kept.optString("phrase"), kept.optBoolean("seen"),
            )
        }.getOrNull()
    }

    fun setBackup(context: Context, backup: Backup?): Boolean = change(context) { all ->
        if (backup == null) {
            all.remove("backup")
        } else {
            all.put(
                "backup",
                JSONObject().put("key", Base64.getEncoder().encodeToString(backup.key)).put("salt", Base64.getEncoder().encodeToString(backup.salt))
                    .put("account", backup.account).put("dirty", backup.dirty).put("phrase", backup.phrase).put("seen", backup.seen),
            )
        }
    }

    /** Marks whether the account copy is behind; nothing happens when there is no copy (any more). */
    @Synchronized
    fun markDirty(context: Context, dirty: Boolean) {
        backup(context)?.let { if (it.dirty != dirty) setBackup(context, it.copy(dirty = dirty)) }
    }

    @Synchronized
    fun markSeen(context: Context) {
        backup(context)?.let { if (!it.seen) setBackup(context, it.copy(seen = true)) }
    }

    @Synchronized
    fun clear(context: Context) {
        File(context.filesDir, FILE).delete()
        File(context.filesDir, "$FILE.new").delete()
    }

    private fun signer(context: Context, app: String): String? = runCatching {
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val certificate = if (Build.VERSION.SDK_INT >= 28) {
            pm.getPackageInfo(app, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo!!.apkContentsSigners[0]
        } else {
            pm.getPackageInfo(app, PackageManager.GET_SIGNATURES).signatures!![0]
        }
        MessageDigest.getInstance("SHA-256").digest(certificate.toByteArray()).joinToString("") { "%02x".format(it) }
    }.getOrNull()

    /** Empty when nothing is kept yet; null when what is kept cannot be opened now (then it is left as it is). */
    private fun read(context: Context): JSONObject? = runCatching {
        val file = File(context.filesDir, FILE)
        if (!file.exists()) return JSONObject()
        try {
            JSONObject(String(seal.open(file.readBytes()), Charsets.UTF_8))
        } catch (e: AEADBadTagException) {
            JSONObject() // the key is gone (a restore, a reset): what was kept cannot come back, so keeping starts over
        }
    }.getOrNull()

    @Synchronized
    private fun change(context: Context, edit: (JSONObject) -> Unit): Boolean = runCatching {
        // A vault that cannot be opened (before the first unlock) is not written over.
        val all = read(context) ?: return false
        edit(all)
        val next = File(context.filesDir, "$FILE.new")
        next.writeBytes(seal.seal(all.toString().toByteArray(Charsets.UTF_8)))
        next.renameTo(File(context.filesDir, FILE))
    }.getOrDefault(false)

    private object KeystoreSeal : Seal {
        private const val ALIAS = "mirza_vault"
        private const val IV = 12

        private fun key(): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (store.getKey(ALIAS, null) as SecretKey?)?.let { return it }
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build(),
                )
                generateKey()
            }
        }

        override fun seal(plain: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
            return cipher.iv + cipher.doFinal(plain)
        }

        override fun open(sealed: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed.copyOfRange(0, IV)))
            return cipher.doFinal(sealed.copyOfRange(IV, sealed.size))
        }
    }
}
