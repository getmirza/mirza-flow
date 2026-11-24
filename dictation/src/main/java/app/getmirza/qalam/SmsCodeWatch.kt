package app.getmirza.qalam

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.auth.api.phone.SmsRetriever
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status

/**
 * Waits for the SMS with the sign-in code (Google's SMS Retriever): the text arrives inside the app, with no permission to
 * read messages. Without Google's services nothing arrives and the person types the code; that always works too.
 */
class SmsCodeWatch(private val context: Context, private val onCode: (String) -> Unit) {
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action != SmsRetriever.SMS_RETRIEVED_ACTION) return
            @Suppress("DEPRECATION")
            val status = intent.getParcelableExtra<Status>(SmsRetriever.EXTRA_STATUS) ?: return
            if (status.statusCode != CommonStatusCodes.SUCCESS) return
            val text = intent.getStringExtra(SmsRetriever.EXTRA_SMS_MESSAGE) ?: return
            OtpText.extract(text)?.let(onCode)
        }
    }

    /** Listens, then asks Google for the next SMS that carries this app's hash. Call before the code is requested. */
    fun start() {
        if (!registered) {
            // Google's services send the text, so the receiver must accept broadcasts from outside the app.
            ContextCompat.registerReceiver(context, receiver, IntentFilter(SmsRetriever.SMS_RETRIEVED_ACTION), ContextCompat.RECEIVER_EXPORTED)
            registered = true
        }
        // A failed start (no Google services) only means the code is typed by hand.
        runCatching { SmsRetriever.getClient(context).startSmsRetriever() }
    }

    fun stop() {
        if (registered) runCatching { context.unregisterReceiver(receiver) }
        registered = false
    }
}

/** This app's SMS Retriever hash, from the certificate it is signed with. Null when the certificate cannot be read. */
object AppSignature {
    fun smsHash(activity: Activity): String? = runCatching {
        val certificate = signingCertificate(activity) ?: return null
        val hex = certificate.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        AppHash.of(activity.packageName, hex)
    }.getOrNull()

    private fun signingCertificate(context: Context): ByteArray? {
        val pm = context.packageManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()?.toByteArray()
        }
    }
}
