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

    enum class Result(val wire: String) {
        OK("ok"), BAD_CHECKSUM("bad_checksum"), WRONG_ABI("wrong_abi"), NOT_A_PACK("not_a_pack"),
        /** The phone's storage failed (full disk): not the file's fault. */
        IO_ERROR("io_error"),
    }

    /**
     * A checked pack ([verify]) or an installed one ([install]). [staged] holds the checked files until the person
     * chooses «نصب» or «لغو» ([discard]); [bytes] is what installing it writes.
     */
    data class Imported(
        val result: Result,
        val model: OfflineModelSpec? = null,
        val staged: File? = null,
        val bytes: Long = 0,
    )

    /** One pinned part: its SHA-256 and its exact size. */
    data class Pin(val sha256: String, val bytes: Long)

    /** What the receiving phone checks against. */
    data class Pins(val engineVersion: String, val engineFiles: Map<String, Map<String, Pin>>, val models: List<OfflineModelSpec>)

    /** At most this many entries, and a manifest and notice of at most this many bytes (security review of alpha64). */
    private const val MAX_ENTRIES = 32
    private const val MAX_SMALL = 64L * 1024

    /** Licences that allow passing the files on, with their notice. NVIDIA's NGC terms do not. */
    private val SHAREABLE_LICENCES = setOf("Apache-2.0", "CC-BY-4.0")

    /** A pack carries the engine pack too, so only models that run on it. */
    fun mayShare(model: OfflineModelSpec) = model.license in SHAREABLE_LICENCES && model.runtime.needsPack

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

    /** Only models the app offers and may pass on (re-check of alpha65: an import never picks a legacy model). */
    fun appPins() = Pins(EnginePack.VERSION, ENGINE_FILES, OfflineModels.all.filter { mayShare(it) && it.offered })

    /** Slack over the parts' pinned sizes for zip headers and the two small files' compressed size. */
    const val MARGIN_BYTES = 1L * 1024 * 1024

    /**
     * The biggest file a real pack can be: the largest engine and the largest model of [pins] (stored at most
     * uncompressed), the manifest and notice at their caps, and [MARGIN_BYTES]. About 160 MB for the app's pins.
     */
    fun maxPackBytes(pins: Pins): Long {
        val engine = pins.engineFiles.values.maxOfOrNull { m -> m.values.sumOf { it.bytes } } ?: 0L
        val model = pins.models.maxOfOrNull { it.downloadBytes } ?: 0L
        return engine + model + 2 * MAX_SMALL + MARGIN_BYTES
    }

    /**
     * The entry count the zip's end record announces (EOCD, last 64 KB + 22 bytes), read before the file is opened
     * as a zip, so a file announcing a million entries never builds a table. -1 when there is no end record.
     */
    fun announcedEntries(file: File): Int {
        java.io.RandomAccessFile(file, "r").use { f ->
            val len = f.length()
            val tail = minOf(len, 65_557L).toInt()
            if (tail < 22) return -1
            val b = ByteArray(tail)
            f.seek(len - tail)
            f.readFully(b)
            for (i in tail - 22 downTo 0) {
                if (b[i] == 0x50.toByte() && b[i + 1] == 0x4b.toByte() && b[i + 2] == 5.toByte() && b[i + 3] == 6.toByte()) {
                    return (b[i + 10].toInt() and 0xFF) or ((b[i + 11].toInt() and 0xFF) shl 8)
                }
            }
            return -1
        }
    }

    /**
     * After a stop between moving an old folder aside and moving the new one in (re-check of alpha65): an aside copy
     * alone comes back; with the new folder in place it is dropped. Run at app start before any engine or model check.
     */
    fun recover(targets: List<File>) {
        for (target in targets) {
            val aside = File(target.parentFile, target.name + ".old")
            if (!aside.exists()) continue
            if (target.exists()) aside.deleteRecursively() else aside.renameTo(target)
        }
    }

    /**
     * Compressed size of each part as it travels in a pack (DEFLATE level 6, as [build] writes it), measured on the
     * hosted files on 2 Dec (light model with the x86_64 engine: 42,921,218 bytes, the real file was the same).
     */
    private val PACKED_ENGINE = mapOf("arm64-v8a" to 9_054_803L, "armeabi-v7a" to 8_168_312L, "x86_64" to 10_071_044L)
    private val PACKED_MODEL = mapOf(
        "shenava-stream-32m" to 32_848_864L, "koochik" to 94_360_074L,
        "en-conformer-small" to 18_973_311L, "en-conformer-medium" to 38_108_641L, "en-fastconformer-large" to 101_037_178L,
    )

    /** The share file's size: what the person sends or receives (coordinator, 2 Dec: one size everywhere). */
    fun packBytes(model: OfflineModelSpec, abi: String): Long =
        (PACKED_ENGINE[abi] ?: 0L) + (PACKED_MODEL[model.id] ?: model.downloadBytes) + 2_000

    /** What installing writes: the engine and the model unpacked. */
    fun installedBytes(model: OfflineModelSpec, abi: String): Long =
        (ENGINE_FILES[abi]?.values?.sumOf { it.bytes } ?: 0L) + model.downloadBytes

    private fun mb(bytes: Long) = (bytes + 500_000) / 1_000_000

    /** «۴۳ مگابایت، پس از نصب ۷۱»: the file's size, then the installed size as a second clause. */
    fun sizeText(model: OfflineModelSpec, abi: String): String {
        val file = mb(packBytes(model, abi))
        val installed = mb(installedBytes(model, abi))
        val fileFa = Dates.persianDigits(file.toString())
        val installedFa = Dates.persianDigits(installed.toString())
        return tr("$fileFa مگابایت، پس از نصب $installedFa", "$file MB, $installed MB once installed")
    }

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
     * Checks [zip] completely into [work] and installs nothing (re-check of alpha65: the import screen is open to other
     * apps, so only the person's «نصب» installs, through [install]). Security review of alpha64: the end record's
     * entry count and the file size are checked before the zip is opened; only pinned names are taken, each at most
     * its pinned size; an unknown, repeated or path-like name, a big manifest, or a model the app does not offer
     * refuses the file. Names are checked before the phone type. On refusal [work] is removed; on success it holds the
     * checked files until [install] or [discard].
     */
    fun verify(zip: File, phoneAbi: String?, pins: Pins, work: File, onWrite: (Long) -> Unit = {}): Imported {
        work.deleteRecursively()
        var ok = false
        try {
            work.mkdirs()
            val r = verifyChecked(zip, phoneAbi, pins, work, onWrite)
            ok = r.result == Result.OK
            return r
        } catch (e: Refused) {
            return Imported(e.result)
        } catch (e: java.io.IOException) {
            // A broken zip says so as a ZipException; anything else is the phone's storage.
            return Imported(if (e is java.util.zip.ZipException) Result.NOT_A_PACK else Result.IO_ERROR)
        } catch (e: Exception) {
            return Imported(Result.NOT_A_PACK)
        } finally {
            if (!ok) work.deleteRecursively()
        }
    }

    /** The person chose «لغو»: the checked files go. */
    fun discard(checked: Imported) {
        checked.staged?.deleteRecursively()
    }

    private fun verifyChecked(zip: File, phoneAbi: String?, pins: Pins, work: File, onWrite: (Long) -> Unit): Imported {
        if (zip.length() > maxPackBytes(pins)) throw Refused(Result.NOT_A_PACK)
        val announced = announcedEntries(zip)
        if (announced < 0 || announced > MAX_ENTRIES) throw Refused(Result.NOT_A_PACK)
        return ZipFile(zip).use { z ->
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
            // Only models this app offers and shares, whatever the file says.
            val model = pins.models.firstOrNull { it.id == manifest.optString("model") && mayShare(it) && it.offered }
                ?: throw Refused(Result.NOT_A_PACK)
            val abi = manifest.optString("abi")
            // Names before the phone type: an unknown file is "not a pack" whatever phone type it names.
            val engineNames = pins.engineFiles.values.flatMap { it.keys }.toSet().map { "engine/$it" }
            val allowed = setOf(MANIFEST, NOTICE) + engineNames + model.files.map { "model/${it.name}" }
            if (names.any { it !in allowed }) throw Refused(Result.NOT_A_PACK)
            if (abi != phoneAbi) return@use Imported(Result.WRONG_ABI, model)
            val engineHashes = pins.engineFiles[abi] ?: return@use Imported(Result.WRONG_ABI, model)
            val wanted: Map<String, Pin> = engineHashes.mapKeys { "engine/${it.key}" } +
                model.files.associate { "model/${it.name}" to Pin(it.sha256, it.bytes) }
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
            Imported(Result.OK, model, staged = work, bytes = wanted.values.sumOf { it.bytes })
        }
    }

    /**
     * The person chose «نصب»: moves the checked files into place folder by folder; each old folder is moved aside
     * first and comes back if anything fails ([recover] finishes the job after a stop). The staged files always go.
     */
    fun install(checked: Imported, engineTo: File, modelTo: (OfflineModelSpec) -> File, beforeMove: (String) -> Unit = {}): Imported {
        val work = checked.staged
        val model = checked.model
        if (checked.result != Result.OK || work == null || model == null) return Imported(Result.NOT_A_PACK)
        val moved = ArrayList<Pair<File, File?>>()
        try {
            for ((step, from, target) in listOf(Triple("engine", File(work, "engine"), engineTo), Triple("model", File(work, "model"), modelTo(model)))) {
                beforeMove(step)
                val old = File(target.parentFile, target.name + ".old").takeIf { target.exists() }
                old?.let { it.deleteRecursively(); if (!target.renameTo(it)) throw java.io.IOException("could not move ${target.name}") }
                moved += target to old
                target.parentFile?.mkdirs()
                // Another storage volume (the model may live on external files): copy instead.
                if (!from.renameTo(target)) from.copyRecursively(target, overwrite = true)
            }
            for ((_, old) in moved) old?.deleteRecursively()
            return Imported(Result.OK, model)
        } catch (e: Exception) {
            for ((target, old) in moved.asReversed()) {
                target.deleteRecursively()
                old?.renameTo(target)
            }
            return Imported(Result.IO_ERROR, model)
        } finally {
            work.deleteRecursively()
        }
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
        val intent = android.content.Intent(ACTION_IMPORT).setPackage(context.packageName).apply {
            if (context !is android.app.Activity) addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    /** The share button's size line: the file's size, the same as on the receiving phone's confirmation. */
    fun sizeText(model: OfflineModelSpec): String = OfflinePackShare.sizeText(model, EnginePack.abi() ?: "arm64-v8a")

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

    /** Blocking: checks the pack in [file]; nothing is installed (the person confirms first, [install]). */
    fun check(context: android.content.Context, file: File): OfflinePackShare.Imported {
        val r = OfflinePackShare.verify(file, EnginePack.abi(), OfflinePackShare.appPins(), File(context.cacheDir, "offline-import"))
        if (r.result != OfflinePackShare.Result.OK) event(r)
        return r
    }

    /** Blocking: the person chose «نصب». On success the model is the one in use for its language. */
    fun install(context: android.content.Context, checked: OfflinePackShare.Imported): OfflinePackShare.Imported {
        val r = OfflinePackShare.install(checked, EnginePack.dir(context), modelTo = { OfflineModel.targetPath(context, it) })
        event(r)
        if (r.result == OfflinePackShare.Result.OK) r.model?.let { OfflineSetup.use(context, it) }
        return r
    }

    /** The person chose «لغو»: the checked files go, and nothing changes. */
    fun cancel(checked: OfflinePackShare.Imported) {
        OfflinePackShare.discard(checked)
        Monitoring.event("offline_pack_imported", mapOf("result" to "cancelled") + (checked.model?.let { mapOf("model" to it.id) } ?: emptyMap()))
    }

    private fun event(r: OfflinePackShare.Imported) =
        Monitoring.event("offline_pack_imported", mapOf("result" to r.result.wire) + (r.model?.let { mapOf("model" to it.id) } ?: emptyMap()))

    /** At app start, before any engine or model check: a stopped install's folders are put right ([OfflinePackShare.recover]). */
    fun recover(context: android.content.Context) {
        OfflinePackShare.recover(listOf(EnginePack.dir(context)) + OfflineModels.all.map { OfflineModel.targetPath(context, it) })
    }

    /** «نصب مدل <name> (<size>)؟» on the confirmation. */
    fun question(checked: OfflinePackShare.Imported): String {
        val model = checked.model ?: return ""
        val size = OfflinePackShare.sizeText(model, EnginePack.abi() ?: "arm64-v8a")
        val name = model.label() + when (model.language) {
            "fa" -> tr(" فارسی", " Persian")
            "en" -> tr(" انگلیسی", " English")
            else -> ""
        }
        return tr("نصب مدل $name ($size)؟", "Install the $name model ($size)?")
    }

    fun message(r: OfflinePackShare.Imported): String = when (r.result) {
        OfflinePackShare.Result.OK -> tr("دیکته‌ی آفلاین نصب شد؛ بدون اینترنت دیکته کنید.", "Offline dictation is installed; dictate without internet.")
        OfflinePackShare.Result.BAD_CHECKSUM -> tr("این فایل سالم نیست یا تغییر کرده؛ چیزی نصب نشد.", "This file is damaged or changed; nothing was installed.")
        OfflinePackShare.Result.WRONG_ABI -> tr("این فایل برای نوع دیگری از گوشی است؛ چیزی نصب نشد.", "This file is for another type of phone; nothing was installed.")
        OfflinePackShare.Result.NOT_A_PACK -> tr("این فایل بسته‌ی دیکته‌ی آفلاین میرزا نیست.", "This file isn't a Mirza offline dictation pack.")
        OfflinePackShare.Result.IO_ERROR -> tr("جای خالی گوشی کافی نیست یا نوشتن ناموفق بود؛ چیزی تغییر نکرد.", "Not enough free space on the phone, or writing failed; nothing changed.")
    }
}
