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

    /** One pinned part: its SHA-256 and its exact size. */
    data class Pin(val sha256: String, val bytes: Long)

    /** What the receiving phone checks against. */
    data class Pins(val engineVersion: String, val engineFiles: Map<String, Map<String, Pin>>, val models: List<OfflineModelSpec>)

    /** At most this many entries, and a manifest and notice of at most this many bytes (security review of alpha64). */
    private const val MAX_ENTRIES = 32
    private const val MAX_SMALL = 64L * 1024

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
            EnginePack.JAR to Pin("4bd0e2c2441fbb1dbc35480134cc2f2d4f8641c7a426b2b3780b86259a118dc1", 93_247),
            EnginePack.LIB to Pin("491b1b6e287fdfe5e0e1ffa918f5e5556299cb14bea7b7b8a0c19468f4156193", 24_177_488),
        ),
        "armeabi-v7a" to mapOf(
            EnginePack.JAR to Pin("4bd0e2c2441fbb1dbc35480134cc2f2d4f8641c7a426b2b3780b86259a118dc1", 93_247),
            EnginePack.LIB to Pin("fd2ab3cac78d88c89e8240900ac00c0548a538d225b44de4d083c13c8b1c792d", 16_498_184),
        ),
        "x86_64" to mapOf(
            EnginePack.JAR to Pin("fd5a2865017195ed19c77ca30cc1435b67deca7820165ca3ba8b5a80debd24a8", 93_247),
            EnginePack.LIB to Pin("9cd971c6a7fc3ec3ea5c22c516ca346c7e395d665cde794e2319e596ec25719b", 27_371_968),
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

    /** Thrown inside [import] to refuse the file with [result]. */
    private class Refused(val result: Result) : Exception()

    /** Copies at most [limit] bytes; one more byte means the part is not what was pinned. */
    private fun copyCapped(input: java.io.InputStream, dest: File, limit: Long, onWrite: (Long) -> Unit, over: Result = Result.BAD_CHECKSUM): Long {
        var total = 0L
        dest.outputStream().use { out ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                onWrite(total)
                if (total > limit) throw Refused(over)
                out.write(buf, 0, n)
            }
        }
        return total
    }

    /**
     * Checks [zip] completely, then installs it: the engine into [engineTo], the model into [modelTo]. Security review
     * of alpha64: only the pinned names are taken, each at most its pinned size (a deflate bomb stops at once); an
     * unknown or repeated name, a path-like name, too many entries or a big manifest refuse the file. Everything is
     * checked in [work], then moved into place folder by folder; a failure leaves the old install as it was. [work] is
     * always removed. [onWrite] and [beforeMove] are for tests.
     */
    fun import(
        zip: File, phoneAbi: String?, pins: Pins, work: File, engineTo: File, modelTo: (OfflineModelSpec) -> File,
        onWrite: (Long) -> Unit = {}, beforeMove: (String) -> Unit = {},
    ): Imported {
        work.deleteRecursively()
        work.mkdirs()
        try {
            return importChecked(zip, phoneAbi, pins, work, engineTo, modelTo, onWrite, beforeMove)
        } catch (e: Refused) {
            return Imported(e.result)
        } catch (e: Exception) {
            return Imported(Result.NOT_A_PACK)
        } finally {
            work.deleteRecursively()
        }
    }

    private fun importChecked(
        zip: File, phoneAbi: String?, pins: Pins, work: File, engineTo: File, modelTo: (OfflineModelSpec) -> File,
        onWrite: (Long) -> Unit, beforeMove: (String) -> Unit,
    ): Imported = ZipFile(zip).use { z ->
        val entries = z.entries().toList()
        if (entries.size > MAX_ENTRIES) throw Refused(Result.NOT_A_PACK)
        val names = entries.map { it.name }
        if (names.size != names.toSet().size) throw Refused(Result.NOT_A_PACK)
        // Names are never used as paths; a path-like one still means the file was made to harm.
        if (names.any { it.startsWith("/") || it.contains("..") || it.contains('\\') }) throw Refused(Result.NOT_A_PACK)
        val manifestEntry = z.getEntry(MANIFEST) ?: throw Refused(Result.NOT_A_PACK)
        val manifestFile = File(work, "manifest")
        z.getInputStream(manifestEntry).use { copyCapped(it, manifestFile, MAX_SMALL, onWrite, Result.NOT_A_PACK) }
        val manifest = runCatching { JSONObject(manifestFile.readText()) }.getOrNull() ?: throw Refused(Result.NOT_A_PACK)
        if (manifest.optInt("format") != FORMAT || manifest.optString("engine") != pins.engineVersion) throw Refused(Result.NOT_A_PACK)
        // Only models this app shares, whatever the file says.
        val model = pins.models.firstOrNull { it.id == manifest.optString("model") && mayShare(it) } ?: throw Refused(Result.NOT_A_PACK)
        val abi = manifest.optString("abi")
        if (abi != phoneAbi) return@use Imported(Result.WRONG_ABI, model)
        val engineHashes = pins.engineFiles[abi] ?: return@use Imported(Result.WRONG_ABI, model)
        val wanted: Map<String, Pin> = engineHashes.mapKeys { "engine/${it.key}" } +
            model.files.associate { "model/${it.name}" to Pin(it.sha256, it.bytes) }
        if (names.any { it != MANIFEST && it != NOTICE && it !in wanted }) throw Refused(Result.NOT_A_PACK)
        z.getEntry(NOTICE)?.let { e -> z.getInputStream(e).use { copyCapped(it, File(work, "notice"), MAX_SMALL, onWrite, Result.NOT_A_PACK) } }
        // Each part: at most its pinned size, then exactly that size and its hash.
        val newEngine = File(work, "engine").apply { mkdirs() }
        val newModel = File(work, "model").apply { mkdirs() }
        for ((name, pin) in wanted) {
            val entry = z.getEntry(name) ?: throw Refused(Result.BAD_CHECKSUM)
            val dest = File(if (name.startsWith("engine/")) newEngine else newModel, name.substringAfter('/'))
            val got = z.getInputStream(entry).use { copyCapped(it, dest, pin.bytes, onWrite) }
            if (got != pin.bytes || !EnginePackFiles.sha256(dest).equals(pin.sha256, ignoreCase = true)) throw Refused(Result.BAD_CHECKSUM)
        }
        newEngine.listFiles()?.forEach { it.setReadOnly() }
        // Into place, one folder at a time: the old folder is moved aside first and comes back if anything fails.
        val moved = ArrayList<Pair<File, File?>>() // target to its old copy
        try {
            for ((step, from, target) in listOf(Triple("engine", newEngine, engineTo), Triple("model", newModel, modelTo(model)))) {
                beforeMove(step)
                val old = File(target.parentFile, target.name + ".old").takeIf { target.exists() }
                old?.let { it.deleteRecursively(); if (!target.renameTo(it)) throw java.io.IOException("could not move ${target.name}") }
                moved += target to old
                target.parentFile?.mkdirs()
                if (!from.renameTo(target)) {
                    // Another storage volume (the model may live on external files): copy, then the copy is the target.
                    from.copyRecursively(target, overwrite = true)
                }
            }
        } catch (e: Exception) {
            for ((target, old) in moved.asReversed()) {
                target.deleteRecursively()
                old?.renameTo(target)
            }
            throw e
        }
        for ((_, old) in moved) old?.deleteRecursively()
        Imported(Result.OK, model)
    }
}

/** The phone side of [OfflinePackShare]: the share sheet, the import screen, and the folders the app installs into. */
object OfflinePackSharing {
    /** Opens the app's import screen (the keyboard app has one; Qalam does not, so its links stay hidden). */
    const val ACTION_IMPORT = "app.getmirza.qalam.IMPORT_OFFLINE_PACK"
    /** The share sheet's request code: its return removes the shared file. */
    const val REQ_SHARE = 0x5A4E

    private fun shareDir(context: android.content.Context) = File(context.cacheDir, "offline-share")

    /** The shared file is ~40-200 MB: removed when the share sheet returns, and at the next app start. */
    fun cleanUp(context: android.content.Context) {
        shareDir(context).deleteRecursively()
        File(context.cacheDir, "offline-import").deleteRecursively()
        File(context.cacheDir, "offline-import.zip").delete()
    }

    fun onShareReturned(context: android.content.Context, requestCode: Int) {
        if (requestCode == REQ_SHARE) shareDir(context).deleteRecursively()
    }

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
        val out = shareDir(context)
        out.deleteRecursively() // one pack at a time in the cache
        val file = OfflinePackShare.build(EnginePack.dir(context), modelDir, model, abi, EnginePack.VERSION, out)
        val uri = androidx.core.content.FileProvider.getUriForFile(context, authority(context), file)
        Monitoring.event("offline_pack_shared", mapOf("model" to model.id, "abi" to abi, "mb" to (file.length() / 1_000_000)))
        val send = android.content.Intent(android.content.Intent.ACTION_SEND)
            .setType(OfflinePackShare.MIME)
            .putExtra(android.content.Intent.EXTRA_STREAM, uri)
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // ClipData makes the read grant reach the receiving app on every Android version (review of alpha64).
        send.clipData = android.content.ClipData.newUri(context.contentResolver, file.name, uri)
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
