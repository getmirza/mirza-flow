package app.getmirza.keyboard.full

import android.content.Context
import android.content.SharedPreferences
import app.getmirza.qalam.DirectBoot
import app.getmirza.qalam.EnginePack
import app.getmirza.qalam.ModelDownloads
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.OfflineEngine
import app.getmirza.qalam.OfflineModel
import app.getmirza.qalam.OfflineModelSpec
import app.getmirza.qalam.OfflineModels
import app.getmirza.qalam.OfflineSetup

/**
 * The English offline speech model as the keyboard offers it (owner, 21 Dec 2026: «مدل صوتی انگلیسی را هم بده»): a row
 * of the models page and a part of the English offer's chip ([MirzaEnglishOffer]).
 *
 * The model is the English one of [OfflineModels] (the light one, unless the person chose another in the settings) and
 * the download is [ModelDownloads], the one download of every offline model; nothing is downloaded here. This object
 * only remembers that the person asked, so that a download which could not start (another one is running, or it waits
 * for Wi-Fi) or did not end (the app was closed) goes on at a later keyboard open ([resume]).
 *
 * The spoken language is not changed: dictation uses this model once the person picks English as the spoken language.
 */
object MirzaEnglishVoice {
    private const val PREFS = "mirza_english_voice"
    private const val KEY_WANTED = "wanted"
    private const val KEY_WIFI_ONLY = "wifi_only"

    fun model(context: Context): OfflineModelSpec = OfflineModels.current(context, "en")

    /**
     * The phone runs the offline engine, and English is not the spoken language already: there the page's voice row
     * («مدل صوتی») is this very model, and it is the one in use.
     */
    fun offered(context: Context): Boolean = OfflineSetup.isSupported() && OfflineModels.language(context) != "en"

    /** The model and the engine it runs on are on the phone. */
    fun ready(context: Context): Boolean = model(context).let {
        OfflineModel.isReady(context, it) && (EnginePack.isInstalled(context) || !it.runtime.needsPack)
    }

    /** The model's download in progress, with its share done. */
    fun running(context: Context): ModelDownloads.State? = ModelDownloads.state?.takeIf { it.modelId == model(context).id }

    /** Megabytes still to download: the model, and the engine when no other model brought it. */
    fun mb(context: Context): Int = OfflineModels.downloadMb(context, model(context))

    /** The person asked for the model and it is not on the phone yet. */
    fun wanted(context: Context): Boolean = prefs(context)?.getBoolean(KEY_WANTED, false) == true

    fun waitsForWifi(context: Context): Boolean = wanted(context) && prefs(context)?.getBoolean(KEY_WIFI_ONLY, false) == true

    /** The last download's failure, in the person's words, until it is tried again. */
    fun error(context: Context): String? = ModelDownloads.errors[model(context).id]

    /** For the offer: the megabytes to download, or null when there is nothing to offer (on the phone, asked for, or not for this phone). */
    fun missingMb(context: Context): Int? =
        if (!DirectBoot.locked(context) && offered(context) && !wanted(context) && running(context) == null && !ready(context)) mb(context) else null

    /** The person asked for the model: now on any line, or ([wifiOnly]) once the phone is on Wi-Fi. */
    fun download(context: Context, wifiOnly: Boolean, surface: String) {
        val prefs = prefs(context) ?: return
        prefs.edit().putBoolean(KEY_WANTED, true).putBoolean(KEY_WIFI_ONLY, wifiOnly).apply()
        Monitoring.event("english_voice_asked", mapOf("model" to model(context).id, "wifi_only" to wifiOnly, "surface" to surface))
        resume(context, asked = true)
    }

    /**
     * Starts the download the person asked for, when it can start: nothing else downloads, and the line is Wi-Fi when
     * they said so. Without [asked] (a keyboard open, another download's end) it also waits for a working internet and
     * leaves a download that failed in this run to the person's own next try, so a broken link is not tried at every
     * keyboard open.
     */
    fun resume(context: Context, asked: Boolean = false) {
        if (!wanted(context) || ModelDownloads.state != null) return
        if (ready(context)) { forget(context); return }
        val model = model(context)
        if (!asked && (!OfflineEngine.isOnline(context) || ModelDownloads.errors.containsKey(model.id))) return
        if (waitsForWifi(context) && MirzaEnglishOffer.metered(context)) return
        start(context.applicationContext, model)
    }

    /** The model leaves the phone (the engine stays: «صدای من» and other models run on it). Off the main thread. */
    fun remove(context: Context) {
        val model = model(context)
        forget(context)
        OfflineModel.delete(context, model)
        ModelDownloads.errors.remove(model.id)
        Monitoring.event("offline_model_deleted", mapOf("model" to model.id))
    }

    private fun forget(context: Context) {
        prefs(context)?.edit()?.remove(KEY_WANTED)?.remove(KEY_WIFI_ONLY)?.apply()
    }

    /** [ModelDownloads.start]. A test puts its own here. */
    @Volatile internal var start: (Context, OfflineModelSpec) -> Boolean = ModelDownloads::start

    private fun prefs(context: Context): SharedPreferences? =
        if (DirectBoot.locked(context)) null else context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun clearForTests(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        start = ModelDownloads::start
    }
}
