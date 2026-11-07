package app.getmirza.qalam

import android.content.Context
import java.io.File
import java.io.IOException

/** Everything offline typing needs on the phone: the engine pack (~9 MB) and the speech model (~33 MB). */
object OfflineSetup {
    const val TOTAL_MB = 42

    /** The pack is the smaller part of the download; the model gets the rest of the progress bar. */
    private const val PACK_SHARE = 0.2f

    fun isReady(context: Context): Boolean = OfflineModel.isReady(context) && EnginePack.isInstalled(context)

    /** False on a phone whose processor type has no engine pack. */
    fun isSupported(): Boolean = EnginePack.abi() != null

    /**
     * Blocking; run off the main thread. Downloads what is missing, checking every file against its
     * pinned SHA-256. [onProgress] gets 0..1 over the whole job, or -1 when a size is unknown.
     */
    fun download(context: Context, isCancelled: () -> Boolean, onProgress: (Float) -> Unit) {
        val abi = EnginePack.abi() ?: throw IOException(tr("این گوشی از موتور آفلاین پشتیبانی نمی‌کند.", "This phone doesn't support the offline engine."))
        AppLog.d("offline-setup", "download start: abi=$abi, packInstalled=${EnginePack.isInstalled(context)}, modelReady=${OfflineModel.isReady(context)}")
        if (!EnginePack.isInstalled(context)) {
            val zip = File(context.cacheDir, "engine-pack.zip")
            try {
                OfflineModel.downloadVerified(listOf(EnginePack.url(abi)), zip, EnginePack.expectedSha256(abi), isCancelled = isCancelled) { p ->
                    onProgress(if (p < 0) -1f else p * PACK_SHARE)
                }
                AppLog.d("offline-setup", "engine pack downloaded and verified (${zip.length()} bytes)")
                EnginePack.install(context, zip, abi)
                AppLog.d("offline-setup", "engine pack installed")
            } finally {
                zip.delete()
            }
        }
        onProgress(PACK_SHARE)

        val dir = OfflineModel.targetDir(context)
        val tokens = File(dir, OfflineModel.TOKENS_TXT)
        if (!hasValidFile(tokens, OfflineModel.TOKENS_SHA256)) {
            OfflineModel.downloadVerified(OfflineModel.TOKENS_URLS, tokens, OfflineModel.TOKENS_SHA256, isCancelled = isCancelled) {}
        }
        val model = File(dir, OfflineModel.MODEL_ONNX)
        if (!hasValidFile(model, OfflineModel.MODEL_SHA256)) {
            OfflineModel.downloadVerified(OfflineModel.MODEL_URLS, model, OfflineModel.MODEL_SHA256, isCancelled = isCancelled) { p ->
                onProgress(if (p < 0) -1f else PACK_SHARE + (1 - PACK_SHARE) * p)
            }
        }
        AppLog.d("offline-setup", "download finished: ready=${isReady(context)}")
        onProgress(1f)
    }

    fun delete(context: Context) {
        OfflineEngine.get(context).release()
        OfflineModel.delete(context)
        EnginePack.delete(context)
    }

    private fun hasValidFile(file: File, sha256: String) =
        file.isFile && file.length() > 0 && EnginePackFiles.sha256(file).equals(sha256, ignoreCase = true)
}
