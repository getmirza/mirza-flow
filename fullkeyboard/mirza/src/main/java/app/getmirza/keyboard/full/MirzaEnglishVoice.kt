package app.getmirza.keyboard.full

import android.content.Context
import android.content.SharedPreferences
import app.getmirza.qalam.DirectBoot
import app.getmirza.qalam.EnginePack
import app.getmirza.qalam.ModelDownloads
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.OfflineEngine
import app.getmirza.qalam.OfflineFallbackDownloads
import app.getmirza.qalam.OfflineModel
import app.getmirza.qalam.OfflineModelSpec
import app.getmirza.qalam.OfflineModels
import app.getmirza.qalam.OfflineSetup

/** The English one ([MirzaLanguageVoice]); the English offer has it beside the next-word model. */
object MirzaEnglishVoice : MirzaLanguageVoice("en")

/** The offline speech models of the keyboard's languages (owner, 31 Dec 2026: every language that is on has its words and its voice). */
object MirzaVoices {
    private val made = java.util.concurrent.ConcurrentHashMap<String, MirzaLanguageVoice>()

    fun of(language: String): MirzaLanguageVoice = if (language == "en") MirzaEnglishVoice else made.getOrPut(language) { MirzaLanguageVoice(language) }

    /** The voices of the languages to choose from on this phone. */
    fun all(context: Context): List<MirzaLanguageVoice> = OfflineModels.languages(context).map(::of)

    /** Goes on with the first download the person asked for ([MirzaLanguageVoice.resume]); the next one follows when it ends. */
    fun resume(context: Context) {
        if (DirectBoot.locked(context) || ModelDownloads.state != null) return
        for (voice in all(context)) { voice.resume(context); if (ModelDownloads.state != null) return }
    }

    /** [language] was switched off: its model goes too, unless a language that is still there runs on the same files. Off the main thread. */
    fun release(context: Context, language: String) {
        if (!OfflineSetup.isSupported() || OfflineModels.forLanguage(language).isEmpty()) return
        val left = OfflineModels.languages(context)
        if (language in left) return // Persian and English stay to speak in
        val voice = of(language)
        val model = voice.model(context)
        val spoken = OfflineModels.forgetLanguage(context, language)
        voice.forget(context)
        stopDownload(context, model)
        OfflineEngine.get(context).release(model)
        val kept = OfflineModels.sharing(model).any { it in left }
        Monitoring.event("language_voice_released", mapOf("language" to language, "model" to model.id, "was_spoken" to spoken, "files_kept" to kept))
        // Switched on again meanwhile: its new download is left alone.
        if (!kept && language !in OfflineModels.languages(context)) voice.remove(context, reason = "language_off")
    }

    /** Stops [model]'s download and waits for its end: files must not go from under it. */
    private fun stopDownload(context: Context, model: OfflineModelSpec) {
        val running = ModelDownloads.state?.takeIf { it.modelId == model.id } ?: return
        if (running.fallback) OfflineFallbackDownloads.stop(context) else ModelDownloads.stop()
        val until = System.currentTimeMillis() + 10_000
        while (ModelDownloads.state?.modelId == model.id && System.currentTimeMillis() < until) Thread.sleep(50)
    }
}

/**
 * The offline speech model of one language as the keyboard offers it: under the language's switch in the settings, on a row
 * of the models page, and for English also in the English offer. First the English one alone (owner, 21 Dec 2026: «مدل صوتی انگلیسی را هم بده»).
 *
 * The model is the language's one of [OfflineModels] and
 * the download is [ModelDownloads], the one download of every offline model; nothing is downloaded here. This object
 * only remembers that the person asked, so that a download which could not start (another one is running, or it waits
 * for Wi-Fi) or did not end (the app was closed) goes on at a later keyboard open ([resume]).
 *
 * The spoken language is not changed: dictation uses this model once the person picks the language as the spoken one.
 */
open class MirzaLanguageVoice(val language: String) {
    // The English keys are from when it was the only one.
    private val suffix = if (language == "en") "" else ".$language"
    private val keyWanted = "wanted$suffix"
    private val keyWifiOnly = "wifi_only$suffix"

    fun model(context: Context): OfflineModelSpec = OfflineModels.current(context, language)

    /** The phone runs a model of this language. */
    fun supported(): Boolean = OfflineSetup.isSupported() && OfflineModels.forLanguage(language).isNotEmpty()

    /**
     * The phone runs the offline engine, and this language is not the spoken language already: there the page's voice row
     * («مدل صوتی») is this very model, and it is the one in use.
     */
    fun offered(context: Context): Boolean = supported() && OfflineModels.language(context) != language

    /** The model and the engine it runs on are on the phone. */
    fun ready(context: Context): Boolean = model(context).let {
        OfflineModel.isReady(context, it) && (EnginePack.isInstalled(context) || !it.runtime.needsPack)
    }

    /** The model's download in progress, with its share done. */
    fun running(context: Context): ModelDownloads.State? = ModelDownloads.state?.takeIf { it.modelId == model(context).id }

    /** Megabytes still to download: the model, and the engine when no other model brought it. */
    fun mb(context: Context): Int = OfflineModels.downloadMb(context, model(context))

    /** The person asked for the model and it is not on the phone yet. */
    fun wanted(context: Context): Boolean = prefs(context)?.getBoolean(keyWanted, false) == true

    fun waitsForWifi(context: Context): Boolean = wanted(context) && prefs(context)?.getBoolean(keyWifiOnly, false) == true

    /** The last download's failure, in the person's words, until it is tried again. */
    fun error(context: Context): String? = ModelDownloads.errors[model(context).id]

    /** For the offer: the megabytes to download, or null when there is nothing to offer (on the phone, asked for, or not for this phone). */
    fun missingMb(context: Context): Int? =
        if (!DirectBoot.locked(context) && offered(context) && !wanted(context) && running(context) == null && !ready(context)) mb(context) else null

    /** The person asked for the model: now on any line, or ([wifiOnly]) once the phone is on Wi-Fi. */
    fun download(context: Context, wifiOnly: Boolean, surface: String) {
        val prefs = prefs(context) ?: return
        ModelDownloads.stoppedByUser.remove(model(context).id) // asked again, also when it has to wait for its turn
        prefs.edit().putBoolean(keyWanted, true).putBoolean(keyWifiOnly, wifiOnly).apply()
        Monitoring.event(if (language == "en") "english_voice_asked" else "language_voice_asked", mapOf("language" to language, "model" to model(context).id, "wifi_only" to wifiOnly, "surface" to surface, "by_itself" to (surface in BY_ITSELF)))
        resume(context, asked = true)
    }

    /**
     * The language was switched on: its model comes by itself, as its word list does (owner, 1 Jan 2027), on Wi-Fi; on
     * the phone's paid line the row says the size and a tap downloads it now.
     */
    fun switchedOn(context: Context, surface: String) {
        if (supported() && !ready(context) && running(context) == null && !wanted(context) && OfflineFallbackDownloads.fitsPhone(context, model(context))) download(context, wifiOnly = true, surface = surface)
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
        if (!asked && model.id in ModelDownloads.stoppedByUser) { forget(context); return }
        if (!asked && (!OfflineEngine.isOnline(context) || ModelDownloads.errors.containsKey(model.id))) return
        if (waitsForWifi(context) && MirzaEnglishOffer.metered(context)) return
        start(context.applicationContext, model)
    }

    /** The spoken language runs on this very file (one Telegram pack holds both): it cannot be removed alone. */
    fun sharedWithSpoken(context: Context): Boolean = OfflineModels.language(context).let { it != language && OfflineModels.current(context, it).dir == model(context).dir }

    /** The model leaves the phone (the engine stays: «صدای من» and other models run on it), but not from under the spoken language. Off the main thread. */
    fun remove(context: Context, reason: String = "user") {
        val model = model(context)
        forget(context)
        if (sharedWithSpoken(context)) return
        OfflineModel.delete(context, model)
        ModelDownloads.errors.remove(model.id)
        Monitoring.event("offline_model_deleted", mapOf("model" to model.id, "language" to language, "reason" to reason))
    }

    internal fun forget(context: Context) {
        prefs(context)?.edit()?.remove(keyWanted)?.remove(keyWifiOnly)?.apply()
    }

    /** [ModelDownloads.start]. A test puts its own here. */
    @Volatile internal var start: (Context, OfflineModelSpec) -> Boolean = ::startDownload

    private fun startDownload(context: Context, model: OfflineModelSpec) = ModelDownloads.start(context, model, leftWifi(context))

    /** True once a download that waits for Wi-Fi is on the phone's paid line: it pauses and goes on at a later keyboard open. */
    internal fun leftWifi(context: Context, now: () -> Long = System::currentTimeMillis): () -> Boolean {
        var asked = 0L
        var paid = false
        return {
            if (now() - asked >= 1_000) { asked = now(); paid = waitsForWifi(context) && MirzaEnglishOffer.metered(context) }
            paid
        }
    }

    private fun prefs(context: Context): SharedPreferences? =
        if (DirectBoot.locked(context)) null else context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun clearForTests(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        start = ::startDownload
    }

    private companion object {
        const val PREFS = "mirza_english_voice"
        /** The surfaces where nobody tapped «download»: the language was switched on, or the first run. */
        val BY_ITSELF = setOf("language_on", "onboarding", "account_settings")
    }
}
