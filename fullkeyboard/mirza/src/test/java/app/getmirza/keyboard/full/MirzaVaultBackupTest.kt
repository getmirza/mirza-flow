package app.getmirza.keyboard.full

import android.content.Context
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Owner, 26 Dec 2026: passwords move to a new phone; the server must not be able to read them. */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, shadows = [ShadowTestWordList::class])
class MirzaVaultBackupTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private class Account(override val account: String = "u1") : MirzaVaultBackup.Remote {
        var vault: String? = null
        var version = 0
        override fun get(): String = JSONObject().put("vault", vault ?: JSONObject.NULL).put("version", version).toString()
        override fun put(body: String): String {
            val sent = JSONObject(body)
            check(sent.getInt("base_version") == version)
            vault = if (sent.isNull("vault")) null else sent.getString("vault")
            version++
            return get()
        }
    }

    private val account = Account()

    @Before fun setUp() {
        MirzaVault.seal = object : MirzaVault.Seal {
            override fun seal(plain: ByteArray) = plain.reversedArray()
            override fun open(sealed: ByteArray) = sealed.reversedArray()
        }
        MirzaVault.onKept = {}
        MirzaVault.clear(context)
        context.getSharedPreferences("mirza_vault_backup", Context.MODE_PRIVATE).edit().clear().commit()
        MirzaVaultBackup.remote = { _: Context -> account }
    }

    private fun mails() = MirzaVault.values(context, MirzaVault.Kind.EMAIL)

    private fun started(): String = (MirzaVaultBackup.start(context, false) as MirzaVaultBackup.Result.Done).phrase!!

    @Test
    fun `backup turns itself on with the phrase kept here and never sent`() {
        MirzaVault.keep(context, MirzaVault.Kind.EMAIL, "ali@example.com")
        val phrase = (MirzaVaultBackup.auto(context) as MirzaVaultBackup.Result.Done).phrase!!
        assertEquals(phrase, MirzaVault.backup(context)!!.phrase)
        assertFalse(MirzaVault.content(context).toString().contains(phrase))
        assertEquals(null, MirzaVaultBackup.auto(context))
    }

    @Test
    fun `before the first unlock nothing is opened or asked`() {
        val users = org.robolectric.Shadows.shadowOf(context.getSystemService(android.os.UserManager::class.java))
        users.setUserUnlocked(false)
        MirzaVaultBackup.look(context)
        assertFalse(MirzaVaultBackup.offerRestore(context))
        assertEquals(null, MirzaVaultBackup.auto(context))
        assertEquals(null, account.vault)
        users.setUserUnlocked(true)
    }

    @Test
    fun `turned off by the person it stays off, also after forgetting`() {
        started()
        MirzaVaultBackup.stop(context)
        MirzaVault.clear(context)
        MirzaVaultBackup.forget(context)
        assertEquals(null, MirzaVaultBackup.auto(context))
        assertEquals(null, account.vault)
    }

    @Test
    fun `a new phone is offered its passwords once a day and never writes over them by itself`() {
        started()
        val first = account.vault
        MirzaVault.clear(context)
        MirzaVaultBackup.forget(context)
        var clock = 100 * 24 * 3_600_000L
        MirzaVaultBackup.now = { clock }
        MirzaVaultBackup.look(context)
        assertTrue(MirzaVaultBackup.offerRestore(context))
        assertFalse(MirzaVaultBackup.offerRestore(context))
        clock += 25 * 3_600_000L
        assertTrue(MirzaVaultBackup.offerRestore(context))
        assertEquals(MirzaVaultBackup.Result.Exists, MirzaVaultBackup.auto(context))
        assertEquals(first, account.vault)
        MirzaVaultBackup.now = { System.currentTimeMillis() }
    }

    @Test
    fun `a new phone gets everything back with the phrase, and the account holds no plain text`() {
        MirzaVault.keep(context, MirzaVault.Kind.EMAIL, "ali@example.com")
        val phrase = started()
        assertFalse(String(java.util.Base64.getDecoder().decode(account.vault), Charsets.ISO_8859_1).contains("ali@"))
        MirzaVault.clear(context)
        assertEquals(MirzaVaultBackup.Result.Wrong, MirzaVaultBackup.restore(context, "AAAA-AAAA-AAAA-AAAA-AAAA"))
        assertEquals(emptyList<String>(), mails())
        assertTrue(MirzaVaultBackup.restore(context, phrase.lowercase().replace("-", " ")) is MirzaVaultBackup.Result.Done)
        assertEquals(listOf("ali@example.com"), mails())
    }

    @Test
    fun `an account copy is not replaced without a yes, and stopping removes it`() {
        started()
        val first = account.vault
        MirzaVault.clear(context)
        assertEquals(MirzaVaultBackup.Result.Exists, MirzaVaultBackup.start(context, false))
        assertEquals(first, account.vault)
        assertTrue(MirzaVaultBackup.start(context, true) is MirzaVaultBackup.Result.Done)
        MirzaVaultBackup.stop(context)
        assertEquals(null, account.vault)
        assertEquals(null, MirzaVault.backup(context))
    }

    @Test
    fun `turning backup off never deletes another phone's copy`() {
        started()
        val old = MirzaVault.backup(context)!!
        MirzaVaultBackup.start(context, true)
        val newer = account.vault
        MirzaVault.setBackup(context, old)
        assertTrue(MirzaVaultBackup.stop(context) is MirzaVaultBackup.Result.Done)
        assertEquals(newer, account.vault)
        assertEquals(null, MirzaVault.backup(context))
    }

    @Test
    fun `a phone under an old phrase never writes over the new copy`() {
        started()
        val old = MirzaVault.backup(context)!!
        MirzaVaultBackup.start(context, true)
        val newer = account.vault
        MirzaVault.setBackup(context, old)
        MirzaVault.keep(context, MirzaVault.Kind.EMAIL, "b@example.com")
        assertEquals(MirzaVaultBackup.Result.Wrong, MirzaVaultBackup.push(context))
        assertEquals(newer, account.vault)
    }
}
