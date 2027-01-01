package app.getmirza.qalam

import android.content.Context
import java.io.File
import java.io.IOException

/** Everything offline typing needs on the phone: the engine pack (~9 MB) and the chosen speech model (see [OfflineModels]). */
object OfflineSetup {

    /** The pack is the smaller part of the download; the model gets the rest of the progress bar. */
    private const val PACK_SHARE = 0.2f

    fun isReady(context: Context): Boolean =
        OfflineModel.isReady(context) && (EnginePack.isInstalled(context) || !OfflineModels.current(context).runtime.needsPack)

    /** False on a phone whose processor type has no engine pack. */
    fun isSupported(): Boolean = EnginePack.abi() != null

    /**
     * Blocking; run off the main thread. Downloads what is missing, checking every file against its
     * pinned SHA-256. [onProgress] gets 0..1 over the whole job, or -1 when a size is unknown.
     */
    fun download(
        context: Context,
        isCancelled: () -> Boolean,
        model: OfflineModelSpec = OfflineModels.current(context),
        andUse: Boolean = true,
        onProgress: (Float) -> Unit,
    ) {
        val abi = EnginePack.abi()
        if (abi == null && model.runtime.needsPack) throw IOException(tr("این گوشی از موتور آفلاین پشتیبانی نمی‌کند.", "This phone doesn't support the offline engine."))
        AppLog.d("offline-setup", "download start: abi=$abi, packInstalled=${EnginePack.isInstalled(context)}, model=${model.id}, modelReady=${OfflineModel.isReady(context, model)}")
        if (model.runtime.needsPack) ensurePack(context, isCancelled) { p -> onProgress(if (p < 0) -1f else p * PACK_SHARE) }
        onProgress(PACK_SHARE)

        // Complete a model where its files already are (internal or external storage), else the preferred place.
        val dir = OfflineModel.find(context, model) ?: OfflineModel.targetDir(context, model)
        // Files in catalog order, progress weighted by size, so the bar moves evenly however many files there are.
        var done = 0L
        for (f in model.files) {
            val dest = File(dir, f.name)
            if (!hasValidFile(dest, f.sha256)) {
                val before = done
                OfflineModel.downloadVerified(f.urls, dest, f.sha256, isCancelled = isCancelled) { p ->
                    onProgress(if (p < 0) -1f else PACK_SHARE + (1 - PACK_SHARE) * (before + p * f.bytes) / model.downloadBytes)
                }
            }
            done += f.bytes
        }
        if (andUse) use(context, model)
        OfflineModel.deleteRemoved(context)
        AppLog.d("offline-setup", "download finished: model=${model.id}, ready=${isReady(context)}")
        onProgress(1f)
    }

    /**
     * Blocking. Downloads and installs the engine pack unless it is on the phone (a speech model that needs it, or the
     * voice model of «صدای من»). [onProgress] gets 0..1 of the pack alone, or -1 when its size is unknown. One at a
     * time: a second caller waits and then finds the pack there.
     */
    @Synchronized
    fun ensurePack(context: Context, isCancelled: () -> Boolean, onProgress: (Float) -> Unit) {
        if (EnginePack.isInstalled(context)) return
        val abi = EnginePack.abi() ?: throw IOException(tr("این گوشی از موتور آفلاین پشتیبانی نمی‌کند.", "This phone doesn't support the offline engine."))
        val zip = File(context.cacheDir, "engine-pack.zip")
        try {
            OfflineModel.downloadVerified(listOf(EnginePack.url(abi)), zip, EnginePack.expectedSha256(abi), isCancelled = isCancelled, onProgress = onProgress)
            AppLog.d("offline-setup", "engine pack downloaded and verified (${zip.length()} bytes)")
            EnginePack.install(context, zip, abi)
            AppLog.d("offline-setup", "engine pack installed")
        } finally {
            zip.delete()
        }
    }

    /**
     * Makes [model] the offline model of its language and that language the offline one. [model] is on the phone.
     * The language's other downloaded models stay (owner, 16 Nov: download up to three, one in use per language), so
     * switching back needs no new download; [deleteModel] removes one.
     * Until this runs, a download in progress never touches the model in use.
     */
    fun use(context: Context, model: OfflineModelSpec, setLanguage: Boolean = true) {
        val before = OfflineModels.current(context, model.language)
        OfflineModels.setCurrent(context, model)
        if (setLanguage) OfflineModels.setLanguage(context, model.language)
        // No release here: a dictation in progress (e.g. live text when a download finishes) keeps its model; the
        // next dictation loads the new one, since prepare() reloads when the model's folder changes (review, 17 Nov).
        if (before.id != model.id) {
            Monitoring.event("offline_model_changed", mapOf("language" to model.language, "from" to before.id, "to" to model.id))
        }
    }

    /** Deletes one downloaded model that is not in use (the one in use goes only with [delete], the whole engine). */
    fun deleteModel(context: Context, model: OfflineModelSpec) {
        // The model in use goes only with [delete]; a half-downloaded one (not on the phone yet) can always go.
        check(OfflineModels.current(context, model.language).id != model.id || !OfflineModel.isReady(context, model)) { "the model in use is deleted with the engine" }
        check(OfflineModels.holders(context, model).isEmpty()) { "another language runs on these files" }
        OfflineModel.delete(context, model)
        Monitoring.event("offline_model_deleted", mapOf("model" to model.id))
    }

    fun delete(context: Context) {
        OfflineEngine.get(context).release()
        OfflineModel.deleteAll(context)
        // The voice model of «صدای من» runs on the engine pack, so it goes with it.
        OwnVoiceStore.deleteModel(context)
        EnginePack.delete(context)
    }

    private fun hasValidFile(file: File, sha256: String) =
        file.isFile && file.length() > 0 && EnginePackFiles.sha256(file).equals(sha256, ignoreCase = true)
}
