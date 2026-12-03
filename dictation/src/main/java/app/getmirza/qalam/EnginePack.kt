package app.getmirza.qalam

import android.content.Context
import android.os.Build
import dalvik.system.DexClassLoader
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * The on-device speech engine lives outside the APK: ~9 MB per phone type, downloaded only when the
 * user turns on offline typing, so everyone else keeps a ~2 MB app. A pack is a zip with the engine's
 * code (`engine.jar`, dexed) and its native library. The app pins each pack's SHA-256 and refuses
 * anything else, because this is code that gets executed.
 *
 * Packs are built by `scripts/build-engine-pack.sh` and published beside the APK.
 */
object EnginePack {
    const val VERSION = "2.0.1"
    const val BASE_URL = "https://getmirza.ir/app/engine"
    const val JAR = "engine.jar"
    const val LIB = "libsherpa-onnx-jni.so"

    /** SHA-256 of each pack zip; change together with VERSION when the engine is rebuilt. */
    private val SHA256 = mapOf(
        "arm64-v8a" to "40449c5ab69647005031603354bec35ba9d6fc5fb07f63532b23da23451f5a36",
        "armeabi-v7a" to "785c3e6f5a4a81f8a78acddc99c272c9d1293c50d776a70c984be1939b123942",
        // The emulator and the rare x86_64 phones (coordinator, 2 Dec). Built 2 Dec from the same AAR; the arm packs
        // above stay the ones built on 29 Oct (a rebuild is not byte-identical).
        "x86_64" to "6774eb8cadce0de3a4d65746942f71c10db2569f423c7ca4927bbb288a661d32",
    )

    /** The pack for this phone, or null when its processor type has none (the app then says so). */
    fun abi(supported: Array<String> = Build.SUPPORTED_ABIS): String? = supported.firstOrNull { it in SHA256 }

    fun fileName(abi: String) = "qalam-engine-$VERSION-$abi.zip"
    fun url(abi: String) = "$BASE_URL/${fileName(abi)}"
    fun expectedSha256(abi: String): String = SHA256.getValue(abi)

    private fun root(context: Context) = File(context.filesDir, "engine")
    fun dir(context: Context) = File(root(context), VERSION)

    fun isInstalled(context: Context): Boolean = File(dir(context), JAR).isFile && File(dir(context), LIB).isFile

    /** Checks [zip] against the pinned hash, unpacks it and makes the files read-only (Android requires that for loaded code). */
    fun install(context: Context, zip: File, abi: String) {
        if (!EnginePackFiles.sha256(zip).equals(expectedSha256(abi), ignoreCase = true)) {
            throw IOException(tr("بسته‌ی موتور سالم نیست؛ دوباره دانلود کنید.", "The engine package is damaged; download it again."))
        }
        val target = dir(context)
        val tmp = File(root(context), "$VERSION.tmp")
        tmp.deleteRecursively()
        tmp.mkdirs()
        try {
            EnginePackFiles.extract(zip, tmp, setOf(JAR, LIB))
            if (!File(tmp, JAR).isFile || !File(tmp, LIB).isFile) throw IOException(tr("بسته‌ی موتور ناقص است.", "The engine package is incomplete."))
            tmp.listFiles()?.forEach { it.setReadOnly() }
            target.deleteRecursively()
            if (!tmp.renameTo(target)) throw IOException(tr("ذخیره‌ی موتور ناموفق بود.", "Saving the engine failed."))
        } finally {
            tmp.deleteRecursively()
        }
        // An older engine version is no longer needed once this one is in place.
        root(context).listFiles()?.filter { it.isDirectory && it.name != VERSION }?.forEach { it.deleteRecursively() }
    }

    fun delete(context: Context) {
        root(context).deleteRecursively()
    }

    private var loader: Pair<String, ClassLoader>? = null

    /**
     * A class loader that sees the engine's code and native library on top of the app's own classes. One per pack
     * folder for the life of the process: Android refuses to open the same native library from a second class
     * loader, so a new loader on every model switch would break offline dictation until the app restarts.
     */
    @Synchronized
    fun classLoader(context: Context): ClassLoader {
        check(isInstalled(context)) { tr("موتور آفلاین دانلود نشده است", "The offline engine isn't downloaded") }
        val d = dir(context)
        loader?.takeIf { it.first == d.absolutePath }?.let { return it.second }
        return DexClassLoader(File(d, JAR).absolutePath, null, d.absolutePath, EnginePack::class.java.classLoader)
            .also { loader = d.absolutePath to it }
    }
}

/** File handling for packs, kept free of Android types so it is tested on the JVM. */
object EnginePackFiles {
    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Unpacks only the [allowed] file names, flat. Anything else in the zip (paths, extra files) is an error. */
    fun extract(zip: File, dest: File, allowed: Set<String>) {
        ZipInputStream(zip.inputStream().buffered()).use { zin ->
            while (true) {
                val entry = zin.nextEntry ?: break
                if (entry.isDirectory) continue
                if (entry.name !in allowed) throw IOException("unexpected file in the engine pack: ${entry.name}")
                File(dest, entry.name).outputStream().use { zin.copyTo(it) }
            }
        }
    }
}
