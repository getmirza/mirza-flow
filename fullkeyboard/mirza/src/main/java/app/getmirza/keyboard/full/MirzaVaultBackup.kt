package app.getmirza.keyboard.full

import android.content.Context
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.Prefs
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Executors
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * The vault's copy on the Mirza account (owner, 26 Dec 2026), so a new phone gets it back. It is sealed on this phone
 * with a key made from a recovery phrase only the person holds; the server keeps bytes it cannot open. The phrase is
 * made here (100 random bits), shown once and never stored; lose it and the copy is lost.
 */
object MirzaVaultBackup {
    interface Remote {
        /** The signed-in account: a copy is never written to another one. */
        val account: String
        fun get(): String
        fun put(body: String): String
    }

    sealed interface Result {
        data class Done(val phrase: String? = null) : Result
        /** The account already holds a copy: restore it, or say it may be replaced. */
        data object Exists : Result
        data object Empty : Result
        data object Wrong : Result
        data object SignedOut : Result
        data object Failed : Result
    }

    /** Null when signed out. Tests put a fake account here. */
    var remote: (Context) -> Remote? = { context ->
        val prefs = Prefs(context.applicationContext)
        val api = MirzaApi(prefs)
        if (!api.auth.isSignedIn) null else object : Remote {
            override val account get() = prefs.userId
            override fun get() = api.keyboardSync()
            override fun put(body: String) = api.putKeyboardSync(body)
        }
    }

    /** All network and key work, one at a time, off the typing path. */
    val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-vault-backup").apply { priority = Thread.MIN_PRIORITY } }

    private val MAGIC = "MV1".toByteArray()
    private const val SALT = 16
    private const val IV = 12
    private const val ROUNDS = 210_000
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val LENGTH = 20

    fun newPhrase(random: SecureRandom = SecureRandom()): String =
        (1..LENGTH).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("").chunked(4).joinToString("-")

    private fun plain(phrase: String) = Digits.toLatin(phrase).uppercase().filter { it in ALPHABET }

    private fun derive(phrase: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(plain(phrase).toCharArray(), salt, ROUNDS, 256)).encoded

    private fun seal(content: JSONObject, key: ByteArray, salt: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }
        return Base64.getEncoder().encodeToString(MAGIC + salt + cipher.iv + cipher.doFinal(content.toString().toByteArray()))
    }

    private fun open(blob: ByteArray, key: ByteArray): JSONObject {
        val iv = blob.copyOfRange(MAGIC.size + SALT, MAGIC.size + SALT + IV)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)) }
        return JSONObject(String(cipher.doFinal(blob.copyOfRange(MAGIC.size + SALT + IV, blob.size)), Charsets.UTF_8))
    }

    private fun saltOf(blob: ByteArray) = blob.copyOfRange(MAGIC.size, MAGIC.size + SALT)

    private class Copy(val blob: ByteArray?, val version: Int)

    private fun read(raw: String): Copy {
        val json = JSONObject(raw)
        val blob = if (json.isNull("vault")) null else Base64.getDecoder().decode(json.getString("vault"))
        return Copy(blob, json.optInt("version", 0))
    }

    private fun write(remote: Remote, vault: String?, version: Int) {
        val body = JSONObject().put("vault", vault ?: JSONObject.NULL).put("base_version", version)
        val answer = JSONObject(remote.put(body.toString()))
        // A server that does not know the field would answer 200 and keep nothing.
        check(if (vault == null) answer.isNull("vault") else answer.optString("vault") == vault)
    }

    private fun guarded(context: Context, work: (Remote) -> Result): Result = try {
        remote(context)?.let(work) ?: Result.SignedOut
    } catch (e: Exception) {
        // The kind of failure only: no address, no content.
        Monitoring.event("vault_backup_failed", mapOf("reason" to e.javaClass.simpleName))
        Result.Failed
    }

    /** Makes a new phrase and writes the first copy. Blocking. */
    fun start(context: Context, replace: Boolean): Result = guarded(context) { remote ->
        val copy = read(remote.get())
        if (copy.blob != null && !replace) return@guarded Result.Exists
        val content = MirzaVault.content(context) ?: return@guarded Result.Failed
        val phrase = newPhrase()
        val salt = ByteArray(SALT).also { SecureRandom().nextBytes(it) }
        val key = derive(phrase, salt)
        write(remote, seal(content, key, salt), copy.version)
        if (!MirzaVault.setBackup(context, MirzaVault.Backup(key, salt, remote.account, false))) return@guarded Result.Failed
        Result.Done(phrase)
    }

    /** Brings the account's copy onto this phone. Blocking. */
    fun restore(context: Context, phrase: String): Result = guarded(context) { remote ->
        val blob = read(remote.get()).blob ?: return@guarded Result.Empty
        val key = derive(phrase, saltOf(blob))
        val content = try {
            open(blob, key)
        } catch (e: AEADBadTagException) {
            return@guarded Result.Wrong
        }
        if (!MirzaVault.merge(context, content) || !MirzaVault.setBackup(context, MirzaVault.Backup(key, saltOf(blob), remote.account, true))) {
            return@guarded Result.Failed
        }
        push(context)
        Result.Done()
    }

    /** Writes what is kept now over the account's copy, after taking in what another phone added. Blocking. */
    fun push(context: Context): Result = guarded(context) { remote ->
        val backup = MirzaVault.backup(context) ?: return@guarded Result.Empty
        if (backup.account != remote.account) return@guarded Result.Empty
        val copy = read(remote.get())
        // No copy any more (turned off on another phone) or one under another phrase: neither is written over.
        val there = copy.blob ?: return@guarded Result.Empty
        if (!saltOf(there).contentEquals(backup.salt)) return@guarded Result.Wrong
        MirzaVault.merge(context, open(there, backup.key))
        val content = MirzaVault.content(context) ?: return@guarded Result.Failed
        write(remote, seal(content, backup.key, backup.salt), copy.version)
        // Something kept while this was on its way still has to follow.
        if (MirzaVault.content(context)?.toString() == content.toString()) MirzaVault.markDirty(context, false)
        Result.Done()
    }

    /**
     * Turns the backup off; this phone keeps what it has. The account's copy is removed only when it is this phone's
     * own (same account, same phrase): another phone's copy is never deleted from here. Blocking.
     */
    fun stop(context: Context): Result = guarded(context) { remote ->
        val backup = MirzaVault.backup(context) ?: return@guarded Result.Done()
        if (backup.account == remote.account) {
            val copy = read(remote.get())
            if (copy.blob != null && saltOf(copy.blob).contentEquals(backup.salt)) write(remote, null, copy.version)
        }
        MirzaVault.setBackup(context, null)
        Result.Done()
    }

    /** Something was kept: the copy follows. A failure is remembered and tried when the keyboard next opens. */
    fun changed(context: Context) {
        val app = context.applicationContext
        if (MirzaVault.backup(app) == null) return
        MirzaVault.markDirty(app, true)
        io.execute { push(app) }
    }

    fun retry(context: Context) {
        val app = context.applicationContext
        io.execute { if (MirzaVault.backup(app)?.dirty == true) push(app) }
    }
}
