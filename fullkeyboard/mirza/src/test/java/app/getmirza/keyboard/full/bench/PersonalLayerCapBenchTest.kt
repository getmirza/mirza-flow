package app.getmirza.keyboard.full.bench

import app.getmirza.keyboard.full.MirzaNextWordLm
import app.getmirza.keyboard.full.MirzaPersonalLm
import java.io.File
import java.lang.management.ManagementFactory
import java.util.Locale
import java.util.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The personal layer's added time per question when it is full (review of 38796346, finding 2): every level at its
 * cap ([MirzaPersonalLm.MAX_ENTRIES]), filled from a Zipf-like stream of made-up Persian words. Per question, what the
 * keyboard adds to the model's own answer: the answers kept ([MirzaPersonalLm.seen]), the strip's mix of 40 answers,
 * the swipe's or the ranking's 8 scores, and the written word learned at the word's end. Thread CPU time.
 * Report: mirza/build/typing-bench/personal-cap.txt. Measures; fails only when far off (10 ms).
 */
class PersonalLayerCapBenchTest {
    private val moduleDir = File(System.getProperty("user.dir")!!)
    private val letters = "ابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهی"

    private fun vocabulary(n: Int, random: Random): List<String> = List(n) {
        String(CharArray(2 + random.nextInt(6)) { letters[random.nextInt(letters.length)] })
    }

    /** A word index with a Zipf-like spread (rank ~ 1/x). */
    private fun draw(random: Random, size: Int): Int = (Math.exp(random.nextDouble() * Math.log(size.toDouble())) - 1).toInt().coerceIn(0, size - 1)

    @Test
    fun theLayerAtItsCap() {
        val random = Random(20261210)
        val vocab = vocabulary(150_000, random)
        val runtime = Runtime.getRuntime()
        fun used(): Long { repeat(3) { System.gc(); Thread.sleep(50) }; return runtime.totalMemory() - runtime.freeMemory() }
        val heapBefore = used()
        val layer = MirzaPersonalLm()
        val ctx = ArrayList<String>()
        var learned = 0
        while (true) {
            val w = vocab[draw(random, vocab.size)]
            layer.learn(ctx.takeLast(2), w, null)
            ctx += w
            if (ctx.size > 30) ctx.subList(0, 10).clear()
            learned++
            if (learned % 10_000 == 0) {
                val full = layer.entries >= 3 * MirzaPersonalLm.MAX_ENTRIES
                if (full) break
                layer.prune()
            }
            if (learned > 3_000_000) break
        }
        val heap = used() - heapBefore
        val cpu = ManagementFactory.getThreadMXBean()
        val times = ArrayList<Long>()
        val learnTimes = ArrayList<Long>()
        repeat(3000) {
            val before = ctx.takeLast(2)
            val target = vocab[draw(random, vocab.size)]
            val model = List(40) { vocab[draw(random, vocab.size)] to -2.0 - it * 0.2 }
            for (k in 0..minOf(3, target.length)) {
                val prefix = target.substring(0, k)
                val answers = model.filter { it.first.startsWith(prefix) }.ifEmpty { model.take(5) }
                val c0 = cpu.currentThreadCpuTime
                layer.seen(before, answers)
                layer.mix(before, prefix, answers).take(3)
                layer.mixScores(before, answers.take(8).map { it.first }, DoubleArray(minOf(8, answers.size)) { -3.0 })
                times += cpu.currentThreadCpuTime - c0
            }
            val c1 = cpu.currentThreadCpuTime
            layer.wrote(before, target)
            learnTimes += cpu.currentThreadCpuTime - c1
            ctx += target
        }
        val file = File(moduleDir, "build/typing-bench/personal-cap-store.txt").apply { parentFile.mkdirs() }
        val t0 = System.nanoTime()
        java.io.FileOutputStream(file).use { out -> val w = out.bufferedWriter(Charsets.UTF_8); layer.write(w); w.flush(); out.fd.sync() }
        val encodeMs = (System.nanoTime() - t0) / 1e6
        val t1 = System.nanoTime()
        val back = file.bufferedReader(Charsets.UTF_8).use { MirzaPersonalLm.read(it) }!!
        val decodeMs = (System.nanoTime() - t1) / 1e6
        repeat(5000) { back.learn(listOf(vocab[it]), vocab[it + 1], null) }
        val t2 = System.nanoTime()
        back.prune()
        val pruneMs = (System.nanoTime() - t2) / 1e6
        val size = file.length()
        file.delete()
        val q = MirzaNextWordLm.speed(times.toLongArray())
        val l = MirzaNextWordLm.speed(learnTimes.toLongArray())
        val report = String.format(
            Locale.ROOT,
            "Personal layer at its cap (%d counts per level; %d counts kept after %d words learned)\n" +
                "  added CPU per question (keep answers, mix 40, score 8): p50 %.3f ms, p95 %.3f ms, max %.3f ms (%d questions)\n" +
                "  learning a written word: p50 %.3f ms, p95 %.3f ms, max %.3f ms\n" +
                "  heap: %.1f MB; store: %.1f MB of text, write (synced) %.0f ms, read %.0f ms, prune of a level over its cap %.0f ms (on the model's thread)\n",
            MirzaPersonalLm.MAX_ENTRIES, layer.entries, learned, q.p50Ms, q.p95Ms, q.maxMs, q.runs, l.p50Ms, l.p95Ms, l.maxMs,
            heap / 1e6, size / 1e6, encodeMs, decodeMs, pruneMs,
        )
        println(report)
        File(moduleDir, "build/typing-bench").mkdirs()
        File(moduleDir, "build/typing-bench/personal-cap.txt").writeText(report)
        assertTrue(report, q.p95Ms < 10)
    }
}
