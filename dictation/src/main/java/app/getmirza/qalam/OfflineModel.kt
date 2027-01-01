package app.getmirza.qalam

import android.content.Context
import java.io.File
import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * How a model is run by the engine pack. Every kind here is in sherpa-onnx 2.0.1 (checked with `javap`), so a new
 * model of a known kind needs no new engine, only a catalog entry.
 */
enum class ModelRuntime(val requiredFiles: List<String>, val needsPack: Boolean = true, val isLive: Boolean = false, val abis: Set<String>? = null) {
    /** NeMo CTC, whole utterance (Shenava, Parakeet CTC). */
    NEMO_CTC(listOf(OfflineModel.MODEL_ONNX, OfflineModel.TOKENS_TXT)),

    /**
     * Cache-aware streaming transducer (Nemotron 3.5 and its per-language fine-tunes). Takes a language prompt.
     * Today the utterance is fed after release, like CTC; live text while speaking is a later step.
     */
    STREAMING_TRANSDUCER(listOf("encoder.onnx", "decoder.onnx", "joiner.onnx", OfflineModel.TOKENS_TXT), isLive = true),

    /**
     * tinyasr (Apache-2.0): the TinyASR language packs and Shenava Rizeh v1.5. The engine is inside the app
     * (libqalam_tinyasr.so), so it needs no engine pack; it decodes live.
     */
    TINYASR(listOf(OfflineModel.MODEL_TZF, OfflineModel.VAD_ONNX), needsPack = false, isLive = true, abis = setOf("arm64-v8a")),
}

/** One file of a model: the app refuses it unless its SHA-256 matches. Our own address comes first in [urls]. */
data class ModelFile(val name: String, val bytes: Long, val sha256: String, val urls: List<String>)

/**
 * One on-device speech model (owner, 16 Nov: people will download a heavier model for better offline text, and for
 * the international plan each language gets a model fine-tuned on that language). A model serves one language; the
 * user picks one model per language. Quality numbers are from our own runs, never only the model card:
 * benchmarks/persian-asr-2026-09-21/results/shenava-offline-choice-20261116.
 */
data class OfflineModelSpec(
    val id: String,
    /** ISO 639-1 code of the spoken language this model was trained for. */
    val language: String,
    val runtime: ModelRuntime,
    /** Short label for the choice control, in the app's language. */
    val label: () -> String,
    /** What this level gives, in everyday words; no model names or error rates (owner, 17 Nov). The size is shown beside it. */
    val note: () -> String,
    /** Folder under the app's storage. */
    val dir: String,
    val files: List<ModelFile>,
    /** Peak memory of a process that loads it and decodes 30 s on uln (2 threads); decides which phones can carry it ([OfflineModels.fits]). */
    val peakRamMb: Int,
    /** The language as the engine names it, when it takes one: `fa-IR` ([ModelRuntime.STREAMING_TRANSDUCER]), `ku-Sorani` ([ModelRuntime.TINYASR]). */
    val languagePrompt: String? = null,
    /** Licence of the weights, kept beside the files we host. */
    val license: String,
    /** False for a model kept only for the people who already have it. */
    val offered: Boolean = true,
    /** Listed only on a phone where no other model of its language runs (the 32-bit phones, see [ModelRuntime.abis]). */
    val fallbackOnly: Boolean = false,
) {
    /** The model to choose when one can (owner, 3 Dec: the new one must be clearly the recommended one). */
    val recommended: Boolean get() = runtime == ModelRuntime.TINYASR

    /** Whether this model's engine has code for one of the phone's processor types [abis]. */
    fun runsOn(abis: List<String>): Boolean =
        (runtime != ModelRuntime.TINYASR || OfflineModels.tinyAsrBundled) &&
            (runtime.abis?.let { allowed -> abis.any { it in allowed } } ?: true)

    val downloadBytes: Long get() = files.sumOf { it.bytes }
}

object OfflineModels {
    /** False in an app built without the tinyasr library (see app/build.gradle.kts): its models are not offered. */
    @Volatile var tinyAsrBundled = true

    /** Rounded size of the engine pack, counted once in the download size shown to the user. */
    const val PACK_BYTES = 9_000_000L
    private const val OURS = "${EnginePack.BASE_URL}/models"
    private const val HF = "https://huggingface.co/Reza2kn"
    /** Peak memory of a tinyasr model (at most 120 MB in the runs on uln), with room. */
    private const val TINY_PEAK_MB = 150
    private const val TOKENS_FA_SHA = "8e192963f6e666dfa5721e5cbd4710bc1ef592460a45f08cefc94b2db16a6954"

    /** A NeMo CTC model hosted at `<OURS>/<id>/`, with optional mirrors of the same bytes. */
    private fun ctcFiles(id: String, modelBytes: Long, modelSha: String, tokensBytes: Long, tokensSha: String, mirror: String? = null) = listOf(
        ModelFile(OfflineModel.TOKENS_TXT, tokensBytes, tokensSha, listOfNotNull("$OURS/$id/${OfflineModel.TOKENS_TXT}", mirror?.let { "$it/${OfflineModel.TOKENS_TXT}" })),
        ModelFile(OfflineModel.MODEL_ONNX, modelBytes, modelSha, listOfNotNull("$OURS/$id/${OfflineModel.MODEL_ONNX}", mirror?.let { "$it/${OfflineModel.MODEL_ONNX}" })),
    )

    private const val TOKENS_EN_SHA = "1adce7866285e6a4aac6208b120d5b8e4302b7cae5f2ae541c343097773fd988"

    /** A streaming transducer hosted at `<OURS>/<id>/` (encoder, decoder, joiner, tokens). */
    private fun transducerFiles(id: String, vararg files: Triple<String, Long, String>) =
        files.map { (name, bytes, sha) -> ModelFile(name, bytes, sha, listOf("$OURS/$id/$name")) }

    /** Telegram's TinyASR pack [pack] heard in [language]: models/[pack].tzf.gz of dkaraush/tinyasr@c2e03f2, unpacked. Languages of one pack share its folder. */
    private fun tiny(language: String, pack: String, bytes: Long, sha: String, engineLanguage: String = language) = OfflineModelSpec(
        id = "tiny-$language", language = language, runtime = ModelRuntime.TINYASR,
        label = { tr("پیشنهادی", "Recommended") },
        note = { tr("کم‌حجم و سبک؛ متن را همان لحظه نشان می‌دهد", "Small and light; shows the text as you speak") },
        dir = "models/tinyasr-$pack",
        files = listOf(
            ModelFile(OfflineModel.MODEL_TZF, bytes, sha, listOf("$OURS/tinyasr-$pack/${OfflineModel.MODEL_TZF}")),
            ModelFile(OfflineModel.VAD_ONNX, 2_204_103L, "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31",
                listOf("$OURS/tinyasr-common/${OfflineModel.VAD_ONNX}", "$OURS/rizeh-v15/${OfflineModel.VAD_ONNX}")),
        ),
        peakRamMb = TINY_PEAK_MB, languagePrompt = engineLanguage, license = "Apache-2.0",
    )

    /**
     * One model per language (owner, 31 Dec); a second one only where the first cannot run ([OfflineModelSpec.fallbackOnly]).
     * Before: three models per language, light to accurate (owner, 16 Nov: three to download per language, one in use per
     * language). The comment above each [OfflineModelSpec.note] keeps its size and how often it gets a word wrong, from our own runs:
     * Persian on our 20 samples, English on 73 LibriSpeech clips (report: shenava-offline-choice-20261116, round 2).
     */
    val all: List<OfflineModelSpec> = listOf(
        // Owner, 31 Dec: Persian is on Telegram's model too, as every language. Of its two packs with Persian this one hears as
        // well as Rizeh v1.5 (16 real clips: 45 of 100 words differ from a draft text against 44; 72 FLEURS clips: 9 against 8),
        // the Persian-only one needs 1.6 times the work and did worse. English is in the same pack: one download for both.
        tiny("fa", "en-fa", 34_619_127L, "35464d05b0f542c898a1194fb7d5abcb99f2743760abcf4dc48934e08a0583c8"),
        // Kept for the people who have it.
        OfflineModelSpec(
            id = "rizeh-v15", language = "fa", runtime = ModelRuntime.TINYASR,
            label = { tr("قبلی", "Previous") },
            // شنوا ریزه ۱٫۵ (Shenava Rizeh v1.5): ۳۷ مگابایت. از هر ۱۰۰ واژه حدود ۲۵ تا اشتباه (کوچیک: ۲۸، بدون مدل زبانی)، متن زنده هم دارد.
            note = { tr("مدل قبلی؛ متن را همان لحظه نشان می‌دهد", "The previous model; shows the text as you speak") },
            dir = "models/shenava-rizeh-v15",
            // Reza2kn/Shenava-Rizeh-v1.5 at a pinned revision, GPL-3.0-or-later (tinyasr engine); our own copy first.
            files = listOf(
                ModelFile(OfflineModel.MODEL_TZF, 34_619_127L, "e04254685527e8d8a708d0cfd2e0dc18d1a589a002e9beb898057c6904dfd78a",
                    listOf("$OURS/rizeh-v15/${OfflineModel.MODEL_TZF}", "$HF/Shenava-Rizeh-v1.5/resolve/1ffa079afe0f093ce9074f1a5cebf8b7101d9813/shenava-rizeh-v1.5.tzf")),
                ModelFile(OfflineModel.VAD_ONNX, 2_204_103L, "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31",
                    listOf("$OURS/rizeh-v15/${OfflineModel.VAD_ONNX}", "$HF/Shenava-Rizeh-v1.5/resolve/1ffa079afe0f093ce9074f1a5cebf8b7101d9813/silero_vad.onnx")),
            ),
            peakRamMb = TINY_PEAK_MB, license = "GPL-3.0-or-later", offered = false,
        ),
        OfflineModelSpec(
            id = "shenava-stream-32m", language = "fa", runtime = ModelRuntime.STREAMING_TRANSDUCER,
            label = { tr("سبک", "Light") },
            // شنوا زنده (Shenava Streaming): شنوا زنده، ۴۳ مگابایت. سریع و کم‌مصرف؛ از هر ۱۰۰ واژه حدود ۳۳ تا اشتباه.
            note = { tr("سریع‌ترین و کم‌حجم‌ترین", "Fastest and smallest") },
            dir = "models/shenava-stream-32m",
            // Our own ONNX export of Reza2kn/shenava-fa-fastconformer-streaming-32m (attention context [70, 13]), INT8.
            files = transducerFiles(
                "shenava-stream-32m",
                Triple(OfflineModel.TOKENS_TXT, 11_862L, "9fdf2c0e7a00b1d6ce223a32a6e5e62a60a08767058d26c5f96021cd000ddda8"),
                Triple("joiner.onnx", 1_244_340L, "46d022b51097927c2902e56d34caeb0d120c1f1f9e93b205d73b460375642eb5"),
                Triple("decoder.onnx", 3_955_864L, "d2f780c0653d79db1e4d1289244db439f5f09cd8a7f3afc956ee6234abaeb890"),
                Triple("encoder.onnx", 38_057_685L, "6ee1adc6df4c8eb47cba5d767e1867516f34bb7565fc11c62e0bccbf26ca9687"),
            ),
            peakRamMb = 154, license = "Apache-2.0", fallbackOnly = true,
        ),
        OfflineModelSpec(
            id = "koochik", language = "fa", runtime = ModelRuntime.NEMO_CTC,
            label = { tr("متعادل", "Balanced") },
            // شنوا کوچیک (Shenava Koochik): شنوا کوچیک، ۱۳۲ مگابایت. از هر ۱۰۰ واژه حدود ۳۱ تا اشتباه.
            note = { tr("دقیق‌تر", "More accurate") },
            dir = "models/shenava-koochik-int8",
            // Our own INT8 copy of PersianML/Shenava-Koochik-v1.0-sherpa-onnx.
            files = ctcFiles("koochik-int8", 131_954_106L, "0eee62598091b73d93a3004866516e7a2d94bc0919b2f4c755d67cb1b82ae06e", 12_236L, TOKENS_FA_SHA),
            peakRamMb = 460, license = "Apache-2.0", offered = false,
        ),
        // Owner, 31 Dec: Telegram's TinyASR replaces the three English models. Telegram has no English-only pack; of its four
        // with English this one made the fewest mistakes (tied with en-ru-uk, which is bigger).
        // On 132 read, meeting and accented clips about 16 of 100 words wrong (light 15, balanced 14, accurate 14).
        tiny("en", "en-fa", 34_619_127L, "35464d05b0f542c898a1194fb7d5abcb99f2743760abcf4dc48934e08a0583c8"),
        OfflineModelSpec(
            id = "en-conformer-small", language = "en", runtime = ModelRuntime.NEMO_CTC,
            label = { tr("سبک", "Light") },
            // NVIDIA Conformer small: NVIDIA Conformer کوچک، ۴۶ مگابایت. از هر ۱۰۰ واژه حدود ۶ تا اشتباه.
            note = { tr("سریع‌ترین و کم‌حجم‌ترین", "Fastest and smallest") },
            dir = "models/en-conformer-small-int8",
            // sherpa-onnx's INT8 export of nvidia/stt_en_conformer_ctc_small, renamed to model.onnx.
            files = ctcFiles("en-conformer-small-int8", 46_419_854L, "66cfde4ce0b6da9e1a4352e58f0c968f87da23070cf229c81ae0d520cddad2a2", 11_611L, TOKENS_EN_SHA),
            peakRamMb = 220, license = "CC-BY-4.0", fallbackOnly = true,
        ),
        OfflineModelSpec(
            id = "en-conformer-medium", language = "en", runtime = ModelRuntime.NEMO_CTC,
            label = { tr("متعادل", "Balanced") },
            // NVIDIA Conformer medium: NVIDIA Conformer متوسط، ۶۸ مگابایت. از هر ۱۰۰ واژه حدود ۵ تا اشتباه.
            note = { tr("دقیق‌تر", "More accurate") },
            dir = "models/en-conformer-medium-int8",
            // sherpa-onnx's INT8 export of NVIDIA NeMo stt_en_conformer_ctc_medium, renamed to model.onnx.
            files = ctcFiles("en-conformer-medium-int8", 67_632_742L, "c6a9ebcdd25bd7a4609ab64e694ce91b7e2503f4a8c77df6daca405b2734df6a", 11_611L, TOKENS_EN_SHA),
            peakRamMb = 291, license = "NGC terms of use", offered = false,
        ),
        OfflineModelSpec(
            id = "en-fastconformer-large", language = "en", runtime = ModelRuntime.NEMO_CTC,
            label = { tr("دقیق", "Accurate") },
            // NVIDIA FastConformer large: NVIDIA FastConformer بزرگ، ۱۳۲ مگابایت. از هر ۱۰۰ واژه حدود ۴ تا اشتباه؛ برای گوشی‌های با حافظه‌ی بیشتر.
            note = { tr("بیشترین دقت، برای گوشی‌های قوی", "Most accurate, for powerful phones") },
            dir = "models/en-fastconformer-large-int8",
            // sherpa-onnx's INT8 export of nvidia/stt_en_fastconformer_ctc_large, renamed to model.onnx.
            files = ctcFiles("en-fastconformer-large-int8", 131_652_491L, "4cfe030e52d0c7022c9c92856ab34139469adc9ab1349ef496fd3e0f95ed7199", 11_433L, "89c165b98df7af718ec0e872177279bfad4ade51331f1be92753c9583a1ef30d"),
            peakRamMb = 444, license = "CC-BY-4.0", offered = false,
        ),
        // Owner, 31 Dec: every language of the keyboard has its Telegram model. Words wrong of 100 on 12 FLEURS clips each:
        // ar 7, tr 15, az 10, de 5, fr 7, ru 8, uk 18, ur 15, hi 11, ckb 25, es 4, it 7, pt 10, nl 11, sv 18, pl 8, cs 5,
        // id 11, ro 11, el 5, he 33. Telegram has no Pashto.
        tiny("ar", "ar", 47_732_701L, "9d7104277ee5cb5e6e2b66ad135ea1eea841ea43b1eb4108227e1ad47bcfaf41"),
        tiny("tr", "tr-az", 37_020_527L, "7026d94521e77c9a85daa14a24a5b255cb27fce9455de2bb4d1c92a3ff2cd3e6"),
        tiny("az", "tr-az", 37_020_527L, "7026d94521e77c9a85daa14a24a5b255cb27fce9455de2bb4d1c92a3ff2cd3e6"),
        tiny("de", "fr-de", 37_013_290L, "18d414e8063fc51930fde88790432d1072043f8a23962c494371471d3cdbb4dc"),
        tiny("fr", "fr-de", 37_013_290L, "18d414e8063fc51930fde88790432d1072043f8a23962c494371471d3cdbb4dc"),
        tiny("ru", "en-ru-uk", 38_257_705L, "78ab8bfdf294829dcc804ec9403283bb9ce4e69483ea59812c49ea5934b7ee69"),
        tiny("uk", "en-ru-uk", 38_257_705L, "78ab8bfdf294829dcc804ec9403283bb9ce4e69483ea59812c49ea5934b7ee69"),
        tiny("ur", "hi-mr-ur", 42_916_681L, "8b936c34c4aa1857425c016e5e304db87419129d3509835fd539ade5ddd4a133"),
        tiny("hi", "hi-mr-ur", 42_916_681L, "8b936c34c4aa1857425c016e5e304db87419129d3509835fd539ade5ddd4a133"),
        tiny("ckb", "ku", 41_178_347L, "0c0a05fb7876b20ebe3abbe58ccddf56f2294561bd75ee175e4a8939f26d20ca", engineLanguage = "ku-Sorani"),
        tiny("es", "en-es-it-pt", 36_923_569L, "93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3"),
        tiny("it", "en-es-it-pt", 36_923_569L, "93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3"),
        tiny("pt", "en-es-it-pt", 36_923_569L, "93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3"),
        tiny("nl", "nl-sv-no-da-is-af", 42_774_575L, "e1e95c3cee91f2c3f812ef772588260b91312858924b791976af831baa1604be"),
        tiny("sv", "nl-sv-no-da-is-af", 42_774_575L, "e1e95c3cee91f2c3f812ef772588260b91312858924b791976af831baa1604be"),
        tiny("pl", "pl-cs-sk", 39_697_123L, "85fe86f3c4dd21c290d8e564def1b3c0b45c92590a39f17baf3205d16189ca84"),
        tiny("cs", "pl-cs-sk", 39_697_123L, "85fe86f3c4dd21c290d8e564def1b3c0b45c92590a39f17baf3205d16189ca84"),
        tiny("id", "id-ms", 37_020_915L, "6cf71c6dff66da4e56b82cba4aa1b2042674cd3da3ba599e84e9fdf9b3533b3b"),
        tiny("ro", "ro-sq", 41_175_750L, "4e87e1938a0ec5c6e709c9e8188cb206e70c85abaa02097ce4ea2d7e6da335bf"),
        tiny("el", "el", 40_113_843L, "1812d4438bf59356ffc03658f2a6889b59a7dec00269f3735a0c7465e55c5c6a"),
        tiny("he", "he", 42_249_722L, "5e31c234cc34fa53237b0064ddf077f2d82379948b7897390817b63c9e6e02bf"),
        // Not offered any more, kept so that people who downloaded it before the choice keep offline dictation
        // without a new download. It is listed only while it is the one in use.
        OfflineModelSpec(
            id = LEGACY_ID, language = "fa", runtime = ModelRuntime.NEMO_CTC,
            label = { tr("قبلی", "Previous") },
            // شنوا ریزه‌پیزه، مدل قبلی: مدل قبلی (شنوا ریزه‌پیزه)، ۳۳ مگابایت. کم‌دقت‌تر از سه مدل تازه.
            note = { tr("مدل قبلی؛ کم‌دقت‌تر از بقیه", "The previous model; less accurate than the others") },
            dir = "models/shenava-rizeh-pizeh",
            // The first model was published at /engine/model/ before there was a choice; that address stays.
            files = listOf(
                ModelFile(OfflineModel.TOKENS_TXT, 12_236L, TOKENS_FA_SHA, listOf("${EnginePack.BASE_URL}/model/${OfflineModel.TOKENS_TXT}", "$HF/Shenava-Rizeh-Pizeh-v1.0-sherpa-onnx/resolve/main/${OfflineModel.TOKENS_TXT}")),
                ModelFile(OfflineModel.MODEL_ONNX, 33_201_018L, "b1478bd8894558c26f0ce8fdd4a52afcc586ed03422510550425f24b21f68f66", listOf("${EnginePack.BASE_URL}/model/${OfflineModel.MODEL_ONNX}", "$HF/Shenava-Rizeh-Pizeh-v1.0-sherpa-onnx/resolve/main/${OfflineModel.MODEL_ONNX}")),
            ),
            peakRamMb = 463, license = "Apache-2.0", offered = false,
        ),
    )

    /** The model of the first offline version, kept for the people who have it. */
    const val LEGACY_ID = "rizeh-pizeh"

    /** Every spoken language with a model, in catalog order. */
    val languages: List<String> get() = all.filter { it.offered }.map { it.language }.distinct()

    /** The languages the person types in; the full keyboard puts its own here, an app without a keyboard has none. */
    @Volatile var enabledLanguages: (Context) -> List<String> = { emptyList() }

    /** The languages to choose from for speaking: Persian, English and the keyboard languages that are on, when a model of theirs runs here. */
    fun languages(context: Context): List<String> =
        (listOf("fa", "en") + runCatching { enabledLanguages(context) }.getOrDefault(emptyList())).distinct().filter { forLanguage(it).isNotEmpty() }

    /** A language's name in its own script, so a speaker finds it whatever the app's language. */
    fun languageName(code: String): String = when (code) {
        "fa" -> "فارسی"
        "en" -> "English"
        "ckb" -> tr("کوردی", "کوردی") // its own name in both
        else -> java.util.Locale(code).let { l -> l.getDisplayLanguage(l).replaceFirstChar { it.titlecase(l) } }
    }

    /** The other languages that run on [model]'s files (one Telegram pack holds several). */
    fun sharing(model: OfflineModelSpec): List<String> = all.filter { it.dir == model.dir && it.id != model.id }.map { it.language }

    /**
     * The other languages that need [model]'s files on the phone: the spoken one, and those whose own model the person
     * downloaded or picked. Deleting [model] must leave the files to them.
     */
    fun holders(context: Context, model: OfflineModelSpec): List<String> {
        if (!OfflineModel.isReady(context, model)) return emptyList()
        val here = languages(context)
        val spoken = language(context)
        return sharing(model).filter { other ->
            other in here && current(context, other).let { it.dir == model.dir && (other == spoken || prefs(context).getString(keyModel(other), null) == it.id) }
        }
    }

    /** The keyboard's other languages that would speak with [model]'s files now: deleting them takes their dictation too, and the person is told. */
    fun lostWith(context: Context, model: OfflineModelSpec): List<String> {
        val here = languages(context)
        return sharing(model).filter { it in here && current(context, it).dir == model.dir && OfflineModel.isReady(context, model) }
    }

    /** The models offered for [language], light to accurate (the old model is not offered). */
    fun forLanguage(language: String, abis: List<String> = deviceAbis()): List<OfflineModelSpec> {
        val here = all.filter { it.language == language && it.offered && it.runsOn(abis) }
        return here.filterNot { it.fallbackOnly }.ifEmpty { here }
    }

    /** The models the settings list: the offered ones, and the one in use when it is not among them (to see or delete it). */
    fun listed(language: String, current: OfflineModelSpec, abis: List<String> = deviceAbis()): List<OfflineModelSpec> {
        val offered = forLanguage(language, abis)
        return offered + listOfNotNull(current.takeIf { it.language == language && it !in offered })
    }

    /** The processor types of this phone; unknown (a JVM test) counts as a 64-bit ARM phone. */
    fun deviceAbis(): List<String> = android.os.Build.SUPPORTED_ABIS?.toList() ?: listOf("arm64-v8a")

    /**
     * Whether [model] can run on a phone with [totalRamMb] of memory. The keyboard decodes inside other apps, so the
     * model may use at most a fifth of the phone's memory (the peak we measured, with headroom); a heavier one would
     * get the keyboard closed by Android. A 3 GB phone takes every model; a 2 GB
     * phone the light and balanced English and the light Persian.
     */
    fun fits(model: OfflineModelSpec, totalRamMb: Long): Boolean = totalRamMb <= 0 || model.peakRamMb * 5L <= totalRamMb

    fun byId(id: String?): OfflineModelSpec? = all.firstOrNull { it.id == id }

    /**
     * The model for [language]: the saved choice when it is a model of that language; with none, the light Persian
     * model when it is already on the phone (users from before the choice keep it, no new download), else the default.
     * A saved model that is not offered on this phone any more counts only while it is there ([savedReady]): deleted, it
     * is not downloaded again, the default is.
     */
    fun resolve(language: String, saved: String?, legacyReady: Boolean, abis: List<String> = deviceAbis(), savedReady: Boolean = true): OfflineModelSpec {
        byId(saved)?.takeIf { it.language == language && it.runsOn(abis) && (savedReady || it in forLanguage(language, abis)) }?.let { return it }
        if (language == "fa" && legacyReady) return byId(LEGACY_ID)!!
        return forLanguage(language, abis).first()
    }

    /**
     * The spoken language offline dictation uses: the user's choice; else Persian when its old model is already on
     * the phone; else Persian or English, the phone's first of the two ([deviceLanguages] puts Persian first on any
     * Persian sign, so Iranian users get Persian whatever the phone's language); else English, as for the app's own
     * language (APP_PLAN 10b: Persian for Persian, English for everyone else). Another language is spoken only once the
     * person picks it: switching its keys on must not take a working model out of use.
     */
    fun pickLanguage(saved: String?, deviceLanguages: List<String>, legacyFaReady: Boolean, languages: List<String> = this.languages): String = when {
        saved != null && saved in languages -> saved
        legacyFaReady -> "fa"
        else -> deviceLanguages.firstOrNull { (it == "fa" || it == "en") && it in languages } ?: "en"
    }

    /** Megabytes still to download to get [model] working (decimal MB, rounded): only what is not on the phone. */
    fun downloadMb(model: OfflineModelSpec, packInstalled: Boolean, modelReady: Boolean = false): Int =
        (((if (modelReady) 0L else model.downloadBytes) + (if (packInstalled || !model.runtime.needsPack) 0L else PACK_BYTES) + 500_000) / 1_000_000).toInt()

    fun downloadMb(context: Context, model: OfflineModelSpec): Int =
        downloadMb(model, EnginePack.isInstalled(context), OfflineModel.isReady(context, model))

    private const val PREFS = "mirza_flow"
    private const val KEY_LANGUAGE = "offline_language"
    private fun keyModel(language: String) = "offline_model.$language"
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun legacyReady(context: Context) = OfflineModel.isReady(context, byId(LEGACY_ID)!!)

    fun language(context: Context): String {
        val saved = prefs(context).getString(KEY_LANGUAGE, null)
        return pickLanguage(saved, deviceSpokenLanguages(context), legacyFaReady = saved == null && legacyReady(context), languages(context))
    }

    fun setLanguage(context: Context, language: String) {
        prefs(context).edit().putString(KEY_LANGUAGE, language).commit()
    }

    /** [language] can no longer be spoken (its keys are off): true when it was the person's spoken language, which is then the default again. */
    fun forgetLanguage(context: Context, language: String): Boolean {
        if (prefs(context).getString(KEY_LANGUAGE, null) != language) return false
        prefs(context).edit().remove(KEY_LANGUAGE).commit()
        return true
    }

    /** The model of [language] (by default the offline language). */
    fun current(context: Context, language: String = language(context)): OfflineModelSpec {
        // Rizeh v1.5 was the Persian default before: a phone that has it and no saved choice keeps it.
        val saved = prefs(context).getString(keyModel(language), null)
            ?: "rizeh-v15".takeIf { language == "fa" && OfflineModel.isReady(context, byId(it)!!) }
        return resolve(
            language, saved, legacyReady = saved == null && language == "fa" && legacyReady(context),
            savedReady = byId(saved)?.let { OfflineModel.isReady(context, it) } == true,
        )
    }

    fun setCurrent(context: Context, model: OfflineModelSpec) {
        prefs(context).edit().putString(keyModel(model.language), model.id).commit()
    }
}

/** A model download failed for a reason the user should read as is (not "no internet"). */
class ModelDownloadException(message: String) : java.io.IOException(message)

/** Model files on the phone: lookup, streamed download, delete. */
object OfflineModel {
    const val MODEL_ONNX = "model.onnx"
    const val MODEL_TZF = "model.tzf"
    const val VAD_ONNX = "silero_vad.onnx"
    const val TOKENS_TXT = "tokens.txt"

    private fun dirs(context: Context, model: OfflineModelSpec) =
        listOfNotNull(context.getExternalFilesDir(model.dir), File(context.filesDir, model.dir))

    /**
     * The folder holding every file [model] needs (external app dir first, then internal storage), or null.
     * Files are checked by size here; their hash was checked when they were downloaded.
     */
    fun find(context: Context, model: OfflineModelSpec = OfflineModels.current(context)): File? =
        dirs(context, model).firstOrNull { d -> model.runtime.requiredFiles.all { File(d, it).let { f -> f.isFile && f.length() > 0 } } }

    fun isReady(context: Context, model: OfflineModelSpec = OfflineModels.current(context)): Boolean = find(context, model) != null

    fun delete(context: Context, model: OfflineModelSpec) {
        dirs(context, model).forEach { it.deleteRecursively() }
    }

    fun deleteAll(context: Context) {
        OfflineModels.all.forEach { delete(context, it) }
        deleteRemoved(context)
    }

    /** Models that left the catalog, by folder: koochik-plus, 175 MB (owner, 31 Dec 2026: removed entirely). */
    private val REMOVED_DIRS = mapOf("models/shenava-koochik-plus-int8" to "koochik-plus")

    /** Frees the space of models the app can no longer use. Called once another model is on the phone. */
    fun deleteRemoved(context: Context) {
        REMOVED_DIRS.forEach { (dir, id) ->
            val there = listOfNotNull(context.getExternalFilesDir(null)?.let { File(it, dir) }, File(context.filesDir, dir)).filter { it.exists() }
            there.forEach { it.deleteRecursively() }
            if (there.isNotEmpty()) Monitoring.event("offline_model_deleted", mapOf("model" to id, "reason" to "removed_from_app"))
        }
        // A half-downloaded Rizeh v1.5 is never finished: the app no longer offers it.
        val rizeh = OfflineModels.byId("rizeh-v15")!!
        if (!isReady(context, rizeh) && bytesOnPhone(context, rizeh) > 0) {
            delete(context, rizeh)
            Monitoring.event("offline_model_deleted", mapOf("model" to rizeh.id, "reason" to "half_done_not_offered"))
        }
    }

    /** Where a new download of [model] is written. */
    /** [targetDir] without making it (recovery must see whether it is there). */
    fun targetPath(context: Context, model: OfflineModelSpec): File =
        context.getExternalFilesDir(null)?.let { File(it, model.dir) } ?: File(context.filesDir, model.dir)

    fun targetDir(context: Context, model: OfflineModelSpec): File {
        val dir = context.getExternalFilesDir(model.dir) ?: File(context.filesDir, model.dir)
        dir.mkdirs()
        return dir
    }

    /**
     * Tries each of [urls] in turn until one delivers a file whose SHA-256 is [sha256]. A file that
     * downloads fine but has the wrong content counts as a failed attempt, never as a ready model.
     */
    fun downloadVerified(
        urls: List<String>,
        dest: File,
        sha256: String,
        client: OkHttpClient = OkHttpClient(),
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
    ) {
        var last: Exception? = null
        // Downloaded under another name and checked there: [dest] only ever exists with the right content, so a
        // crash between download and check can never leave an unchecked file that looks ready.
        val unchecked = File(dest.path + ".unchecked")
        for (url in urls) {
            try {
                download(url, unchecked, client, isCancelled, onProgress)
                if (EnginePackFiles.sha256(unchecked).equals(sha256, ignoreCase = true)) {
                    dest.delete()
                    if (!unchecked.renameTo(dest)) throw IOException(tr("ذخیره‌ی مدل ناموفق بود", "Saving the model failed"))
                    return
                }
                unchecked.delete()
                last = ModelDownloadException(tr("فایل دانلودشده سالم نیست؛ دوباره امتحان کنید.", "The downloaded file is damaged; try again."))
            } catch (e: Exception) {
                if (isCancelled()) throw e
                last = e
            }
        }
        throw last ?: IOException(tr("دانلود ناموفق بود", "Download failed"))
    }

    /** Size of one request; a broken link costs at most this much again (owner, 17 Nov: models come in pieces). */
    const val PIECE_BYTES = 4L * 1024 * 1024
    /** Failures in a row, with no new byte in between, before the download gives up (the pieces stay). */
    const val RETRIES = 5

    /**
     * Blocking; run off the main thread. Fetches [url] in pieces of [pieceBytes] (HTTP Range) into `<file>.part`
     * and renames it to [dest] when complete, so a broken download never looks like a ready model. What is in the
     * part file stays when the link breaks, the download is stopped, or the app closes: the next call continues
     * from that byte. A dropped piece is asked for again, waiting a little longer each time, up to [RETRIES] times
     * in a row. A server that ignores Range sends the whole file, which is then taken from the start.
     * [onProgress] gets 0..1, or -1 when the size is unknown. [isCancelled] is polled between reads.
     */
    fun download(
        url: String,
        dest: File,
        client: OkHttpClient = OkHttpClient(),
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
        pieceBytes: Long = PIECE_BYTES,
        pause: (Long) -> Unit = { Thread.sleep(it) },
    ) {
        if (url.isBlank()) throw IOException(tr("نشانی دانلود مدل تنظیم نشده است", "The model download address isn't set"))
        val part = File(dest.path + ".part")
        var total = -1L
        var failures = 0
        while (true) {
            if (isCancelled()) throw IOException(tr("دانلود لغو شد", "Download cancelled"))
            val have = if (part.isFile) part.length() else 0L
            if (total in 0..have) break
            try {
                val piece = fetchPiece(url, part, have, pieceBytes, client, isCancelled) { now ->
                    onProgress(if (total > 0) now.toFloat() / total else -1f)
                }
                if (piece.total >= 0) total = piece.total
                if (piece.whole || piece.total < 0) break
                failures = 0
            } catch (e: ModelDownloadException) {
                throw e
            } catch (e: IOException) {
                if (isCancelled()) throw e
                // A piece that brought new bytes is progress: the count of failures in a row starts again.
                if (part.length() > have) failures = 0
                if (++failures > RETRIES) throw e
                AppLog.d("offline-setup", "piece failed at $have (${e.message}); retry $failures of $RETRIES")
                pause(minOf(1000L shl (failures - 1), 16_000L))
            }
        }
        if (total > 0 && part.length() != total) throw IOException(tr("دانلود ناقص ماند", "Download incomplete"))
        dest.delete()
        if (!part.renameTo(dest)) throw IOException(tr("ذخیره‌ی مدل ناموفق بود", "Saving the model failed"))
    }

    /** [total] is the whole file's size (-1 unknown); [whole] is true when the server sent all of it, not a piece. */
    private class Piece(val total: Long, val whole: Boolean)

    /** Asks for the bytes from [have] on (at most [size]) and adds them to [part]; [onBytes] gets the new length. */
    private fun fetchPiece(url: String, part: File, have: Long, size: Long, client: OkHttpClient, isCancelled: () -> Boolean, onBytes: (Long) -> Unit): Piece {
        val request = Request.Builder().url(url).header("Range", "bytes=$have-${have + size - 1}").build()
        client.newCall(request).execute().use { resp ->
            // Nothing after the bytes already here: the part file is the whole file (its hash is checked next).
            if (resp.code == 416 && have > 0) return Piece(have, whole = true)
            if (!resp.isSuccessful) {
                AppLog.d("offline-setup", "download refused: HTTP ${resp.code} for $url")
                val text = tr("الان نشد؛ چند دقیقه‌ی دیگر دوباره امتحان کنید.", "That did not work right now; try again in a few minutes.")
                // A server error may pass; a missing file will not.
                if (resp.code >= 500) throw IOException(text)
                throw ModelDownloadException(
                    if (resp.code in 400..499) tr("این فایل الان روی سرور میرزا نیست؛ بعداً دوباره امتحان کنید.", "This file isn't on Mirza's server right now; try again later.")
                    else text,
                )
            }
            val body = resp.body ?: throw IOException(tr("پاسخ خالی از سرور", "Empty response from the server"))
            val ranged = resp.code == 206
            val expected = body.contentLength()
            val total = if (ranged) resp.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: -1L else expected
            var length = if (ranged) have else 0L
            body.byteStream().use { input ->
                java.io.FileOutputStream(part, ranged).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (isCancelled()) throw IOException(tr("دانلود لغو شد", "Download cancelled"))
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        length += n
                        onBytes(length)
                    }
                }
            }
            val got = length - (if (ranged) have else 0L)
            if (expected >= 0 && got != expected) throw IOException(tr("دانلود ناقص ماند", "Download incomplete"))
            return Piece(total, whole = !ranged)
        }
    }

    /**
     * How much of [model] is on the phone, finished files and half-downloaded ones, by size (no hashing): what a
     * stopped download has kept.
     */
    fun bytesOnPhone(context: Context, model: OfflineModelSpec): Long = dirs(context, model).maxOfOrNull { dir ->
        model.files.sumOf { f ->
            listOf(f.name, "${f.name}.unchecked", "${f.name}.unchecked.part").map { File(dir, it) }
                .firstOrNull { it.isFile }?.length()?.coerceAtMost(f.bytes) ?: 0L
        }
    } ?: 0L
}
