package app.getmirza.keyboard.full

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import app.getmirza.qalam.tr

/**
 * The phone's own lock (fingerprint, face, PIN or pattern) before a kept password is used. A keyboard cannot show the
 * system's prompt itself, so a see-through activity does. A phone with no screen lock has nothing to ask.
 */
object MirzaUnlock {
    /** Tests answer here. */
    var ask: (Context, (Boolean) -> Unit) -> Unit = { context, done ->
        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!keyguard.isDeviceSecure) {
            done(true)
        } else {
            waiting = done
            context.startActivity(Intent(context, MirzaUnlockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    internal var waiting: ((Boolean) -> Unit)? = null
}

class MirzaUnlockActivity : Activity() {
    private var answered = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val title = tr("پر کردن رمز", "Fill the password")
        if (Build.VERSION.SDK_INT >= 30) {
            BiometricPrompt.Builder(this)
                .setTitle(title)
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build()
                .authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = answer(true)
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = answer(false)
                })
        } else {
            @Suppress("DEPRECATION")
            val confirm = (getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).createConfirmDeviceCredentialIntent(title, null)
            @Suppress("DEPRECATION")
            if (confirm == null) answer(true) else startActivityForResult(confirm, 1)
        }
    }

    @Deprecated("Below Android 11 the lock screen answers here")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) = answer(resultCode == RESULT_OK)

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) answer(false)
    }

    private fun answer(ok: Boolean) {
        if (answered) return
        answered = true
        val done = MirzaUnlock.waiting
        MirzaUnlock.waiting = null
        finish()
        done?.invoke(ok)
    }
}
