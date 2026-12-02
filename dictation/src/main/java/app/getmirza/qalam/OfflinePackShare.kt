package app.getmirza.qalam

import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONObject

/**
 * Sharing a downloaded offline model with another phone (owner, 2 Dec): one file holds the engine for one phone type
 * and one model, so the other phone needs no download. Telegram, Bluetooth or Quick Share carry it.
 *
 * The receiving phone trusts nothing in the file: each part is checked against the hashes pinned in the app
 * ([EnginePack] for the engine, [OfflineModels] for the model) before anything is installed; a pack for another phone
 * type is refused. Only models whose licence allows passing them on are shared ([mayShare]): Apache-2.0 and CC-BY-4.0,
 * with their notice in the file. No network is used.
 */
object OfflinePackShare {
    const val FORMAT = 1
    const val MANIFEST = "mirza-pack.json"
    const val NOTICE = "NOTICE.txt"
    const val MIME = "application/zip"

    enum class Result(val wire: String) { OK("ok"), BAD_CHECKSUM("bad_checksum"), WRONG_ABI("wrong_abi"), NOT_A_PACK("not_a_pack") }

    data class Imported(val result: Result, val model: OfflineModelSpec? = null)

    /** What the receiving phone checks against. */
    data class Pins(val engineVersion: String, val engineFiles: Map<String, Map<String, String>>, val models: List<OfflineModelSpec>)

    /** Licences that allow passing the files on, with their notice. NVIDIA's NGC terms do not. */
    private val SHAREABLE_LICENCES = setOf("Apache-2.0", "CC-BY-4.0")

    fun mayShare(model: OfflineModelSpec) = model.license in SHAREABLE_LICENCES

    fun shareable(id: String) = OfflineModels.all.any { it.id == id && mayShare(it) }

    /**
     * SHA-256 of the unpacked engine files (the app pins the zips' hashes in [EnginePack]; these are the same
     * zips' contents, hosted at getmirza.ir/app/engine on 29 Oct (arm) and 2 Dec (x86_64)).
     */
    private val ENGINE_FILES = mapOf(
        "arm64-v8a" to mapOf(
            EnginePack.JAR to "4bd0e2c2441fbb1dbc35480134cc2f2d4f8641c7a426b2b3780b86259a118dc1",
            EnginePack.LIB to "491b1b6e287fdfe5e0e1ffa918f5e5556299cb14bea7b7b8a0c19468f4156193",
        ),
        "armeabi-v7a" to mapOf(
            EnginePack.JAR to "4bd0e2c2441fbb1dbc35480134cc2f2d4f8641c7a426b2b3780b86259a118dc1",
            EnginePack.LIB to "fd2ab3cac78d88c89e8240900ac00c0548a538d225b44de4d083c13c8b1c792d",
        ),
        "x86_64" to mapOf(
            EnginePack.JAR to "fd5a2865017195ed19c77ca30cc1435b67deca7820165ca3ba8b5a80debd24a8",
            EnginePack.LIB to "9cd971c6a7fc3ec3ea5c22c516ca346c7e395d665cde794e2319e596ec25719b",
        ),
    )

    fun appPins() = Pins(EnginePack.VERSION, ENGINE_FILES, OfflineModels.all.filter(::mayShare))

    fun fileName(model: OfflineModelSpec, engineVersion: String, abi: String) = "mirza-offline-${model.id}-$engineVersion-$abi.zip"

    /** The licence notice that travels with the files. */
    private fun notice(model: OfflineModelSpec) = """
        Mirza offline dictation pack: the speech engine (sherpa-onnx, Apache-2.0, with ONNX Runtime, MIT) and the
        speech model "${model.id}" (${model.license}). The model's own notice and source are at
        https://getmirza.ir/app/engine/models/ (LICENSE and NOTICE next to each model).
    """.trimIndent()

    /** Writes the pack for [model] from the engine in [engineDir] and the model in [modelDir] into [outDir]. */
    fun build(engineDir: File, modelDir: File, model: OfflineModelSpec, abi: String, engineVersion: String, outDir: File): File {
        require(mayShare(model)) { "model ${model.id} may not be shared (${model.license})" }
        outDir.mkdirs()
        val out = File(outDir, fileName(model, engineVersion, abi))
        val tmp = File(outDir, out.name + ".tmp")
        ZipOutputStream(tmp.outputStream().buffered()).use { zip ->
            fun put(name: String, bytes: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
            fun putFile(name: String, file: File) {
                zip.putNextEntry(ZipEntry(name))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            put(MANIFEST, JSONObject().put("format", FORMAT).put("model", model.id).put("engine", engineVersion).put("abi", abi).toString().toByteArray())
            put(NOTICE, notice(model).toByteArray())
            for (name in listOf(EnginePack.JAR, EnginePack.LIB)) putFile("engine/$name", File(engineDir, name))
            for (f in model.files) putFile("model/${f.name}", File(modelDir, f.name))
        }
        if (!tmp.renameTo(out)) { tmp.delete(); throw IOException("could not write ${out.name}") }
        return out
    }

    /**
     * Checks [zip] completely, then installs it: the engine into [engineTo], the model into [modelTo]. Nothing is
     * installed unless every part matches the [pins]; [work] holds the checked files meanwhile.
     */
    fun import(zip: File, phoneAbi: String?, pins: Pins, work: File, engineTo: File, modelTo: (OfflineModelSpec) -> File): Imported {
        work.deleteRecursively()
        work.mkdirs()
        try {
            val manifest = runCatching {
                ZipFile(zip).use { z -> z.getEntry(MANIFEST)?.let { JSONObject(z.getInputStream(it).readBytes().decodeToString()) } }
            }.getOrNull() ?: return Imported(Result.NOT_A_PACK)
            if (manifest.optInt("format") != FORMAT || manifest.optString("engine") != pins.engineVersion) return Imported(Result.NOT_A_PACK)
            val model = pins.models.firstOrNull { it.id == manifest.optString("model") } ?: return Imported(Result.NOT_A_PACK)
            val abi = manifest.optString("abi")
            if (abi != phoneAbi) return Imported(Result.WRONG_ABI, model)
            val engineHashes = pins.engineFiles[abi] ?: return Imported(Result.WRONG_ABI, model)
            val wanted = engineHashes.mapKeys { "engine/${it.key}" } + model.files.associate { "model/${it.name}" to it.sha256 }
            // Only the expected names are read, each to its own file under [work]; no path from the file is used.
            ZipFile(zip).use { z ->
                for ((name, sha) in wanted) {
                    val entry = z.getEntry(name) ?: return Imported(Result.BAD_CHECKSUM, model)
                    val dest = File(work, name.replace('/', '_'))
                    z.getInputStream(entry).use { input -> dest.outputStream().use { input.copyTo(it) } }
                    if (!EnginePackFiles.sha256(dest).equals(sha, ignoreCase = true)) return Imported(Result.BAD_CHECKSUM, model)
                }
            }
            // Every part is right: install. The engine as [EnginePack.install] leaves it (read-only, one version).
            engineTo.mkdirs()
            for (name in engineHashes.keys) {
                val target = File(engineTo, name)
                target.setWritable(true)
                File(work, "engine_$name").copyTo(target, overwrite = true)
                target.setReadOnly()
            }
            val modelDir = modelTo(model).apply { mkdirs() }
            for (f in model.files) File(work, "model_${f.name}").copyTo(File(modelDir, f.name), overwrite = true)
            return Imported(Result.OK, model)
        } finally {
            work.deleteRecursively()
        }
    }
}

/** The phone side of [OfflinePackShare]: the share sheet, the import screen, and the folders the app installs into. */
object OfflinePackSharing {
    /** Opens the app's import screen (the keyboard app has one; Qalam does not, so its links stay hidden). */
    const val ACTION_IMPORT = "app.getmirza.qalam.IMPORT_OFFLINE_PACK"

    private fun authority(context: android.content.Context) = "${context.packageName}.logs"

    fun canShare(context: android.content.Context) =
        context.packageManager.resolveContentProvider(authority(context), 0) != null

    fun canImport(context: android.content.Context) =
        context.packageManager.resolveActivity(android.content.Intent(ACTION_IMPORT).setPackage(context.packageName), 0) != null

    fun openImport(context: android.content.Context) {
        runCatching { context.startActivity(android.content.Intent(ACTION_IMPORT).setPackage(context.packageName)) }
    }

    /**
     * The share file's size, in decimal megabytes: the model (already compressed) and the engine as it travels
     * compressed (the hosted engine zip for this phone type, about 9-10 MB), not as unpacked on the phone (24-27 MB).
     */
    fun sizeMb(context: android.content.Context, model: OfflineModelSpec): Int {
        val engine = EnginePack.abi()?.let { ENGINE_ZIP_BYTES[it] } ?: 0L
        return ((engine + model.downloadBytes + 500_000) / 1_000_000).toInt()
    }

    /** The hosted engine zips' sizes (engine.json): what the engine adds to a share file. */
    private val ENGINE_ZIP_BYTES = mapOf("arm64-v8a" to 9_034_981L, "armeabi-v7a" to 8_152_713L, "x86_64" to 10_025_332L)

    /** Blocking: writes the pack into the app's cache and returns the share sheet for it. */
    fun shareIntent(context: android.content.Context, model: OfflineModelSpec): android.content.Intent {
        val abi = EnginePack.abi() ?: throw IOException("no engine for this phone")
        val modelDir = OfflineModel.find(context, model) ?: throw IOException("model not on the phone")
        val out = File(context.cacheDir, "offline-share")
        out.listFiles()?.forEach { it.delete() } // one pack at a time in the cache
        val file = OfflinePackShare.build(EnginePack.dir(context), modelDir, model, abi, EnginePack.VERSION, out)
        val uri = androidx.core.content.FileProvider.getUriForFile(context, authority(context), file)
        Monitoring.event("offline_pack_shared", mapOf("model" to model.id, "abi" to abi, "mb" to (file.length() / 1_000_000)))
        val send = android.content.Intent(android.content.Intent.ACTION_SEND)
            .setType(OfflinePackShare.MIME)
            .putExtra(android.content.Intent.EXTRA_STREAM, uri)
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return android.content.Intent.createChooser(send, tr("ارسال به گوشی دیگر", "Send to another phone"))
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** Blocking: checks and installs the pack in [file]; on success the model is the one in use for its language. */
    fun import(context: android.content.Context, file: File): OfflinePackShare.Imported {
        val r = OfflinePackShare.import(
            file, EnginePack.abi(), OfflinePackShare.appPins(), File(context.cacheDir, "offline-import"),
            EnginePack.dir(context), modelTo = { OfflineModel.targetDir(context, it) },
        )
        Monitoring.event("offline_pack_imported", mapOf("result" to r.result.wire) + (r.model?.let { mapOf("model" to it.id) } ?: emptyMap()))
        if (r.result == OfflinePackShare.Result.OK) r.model?.let { OfflineSetup.use(context, it) }
        return r
    }

    fun message(r: OfflinePackShare.Imported): String = when (r.result) {
        OfflinePackShare.Result.OK -> tr("دیکته‌ی آفلاین نصب شد؛ بدون اینترنت دیکته کنید.", "Offline dictation is installed; dictate without internet.")
        OfflinePackShare.Result.BAD_CHECKSUM -> tr("این فایل سالم نیست یا تغییر کرده؛ چیزی نصب نشد.", "This file is damaged or changed; nothing was installed.")
        OfflinePackShare.Result.WRONG_ABI -> tr("این فایل برای نوع دیگری از گوشی است؛ چیزی نصب نشد.", "This file is for another type of phone; nothing was installed.")
        OfflinePackShare.Result.NOT_A_PACK -> tr("این فایل بسته‌ی دیکته‌ی آفلاین میرزا نیست.", "This file isn't a Mirza offline dictation pack.")
    }
}
