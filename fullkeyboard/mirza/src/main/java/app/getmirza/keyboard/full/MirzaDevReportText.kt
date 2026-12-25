package app.getmirza.keyboard.full

import app.getmirza.qalam.AppLanguage
import app.getmirza.qalam.DevReport
import app.getmirza.qalam.tr

/** The developer report in plain words. The technical lines stay as they are, under «جزئیات فنی». */
object MirzaDevReportText {
    private const val GOOD_MS = 500
    private const val MIDDLE_MS = 1000

    /** [value] in the digits of the keyboard's language. */
    private fun num(value: Any): String = value.toString().let { text ->
        if (!AppLanguage.isFa) text
        else text.map { if (it in '0'..'9') '۰' + (it - '0') else if (it == '.') '٫' else it }.joinToString("")
    }

    private fun ms(value: Long?) = value?.let(::num) ?: "—"

    fun server(name: String, probe: DevReport.Probe, vpn: Boolean): String {
        val head = if (probe.ok) {
            val grade = when {
                probe.totalMs < GOOD_MS -> tr("خوب", "good")
                probe.totalMs <= MIDDLE_MS -> tr("متوسط", "fair")
                else -> tr("کند", "slow")
            }
            tr("$name: $grade، ${num(probe.totalMs)} میلی‌ثانیه", "$name: $grade, ${probe.totalMs} ms")
        } else {
            val where = probe.code?.let { tr("خطای ${num(it)}", "error $it") } ?: when (probe.failedAt) {
                "dns" -> tr("آدرس پیدا نشد", "address not found")
                "tcp" -> tr("وصل نشد", "no connection")
                "tls" -> tr("امن‌سازی نشد", "could not secure")
                else -> tr("جواب نیامد", "no answer")
            }
            tr("$name: ناموفق (${where})، بعد از ${num(probe.totalMs)} میلی‌ثانیه", "$name: failed ($where) after ${probe.totalMs} ms")
        }
        // Behind a VPN or a proxy the phone connects to it, not to the server.
        val through = if (vpn || probe.proxy) tr(" (با فیلترشکن معنایی ندارد)", " (means nothing with a VPN)") else ""
        return head + "\n" + listOf(
            tr("پیدا کردن آدرس ", "address ") + ms(probe.dnsMs),
            tr("وصل‌شدن ", "connect ") + ms(probe.tcpMs) + through,
            tr("امن‌سازی ", "secure ") + ms(probe.tlsMs),
            tr("جواب ", "answer ") + ms(probe.answerMs),
        ).joinToString(" · ")
    }

    /** One kept line of [DevReport.record] («MM-dd HH:mm:ss name=value …»); the names of alpha 7 are read too. */
    fun dictation(line: String): String {
        val parts = line.split(' ')
        val old = mapOf("recorded_s" to "audio_s", "wait_ms" to "finalize_ms")
        val data = parts.drop(2).filter { '=' in it }
            .associate { it.substringBefore('=').let { name -> old[name] ?: name } to it.substringAfter('=') }
        val time = num(parts.getOrElse(1) { "" }.substringBeforeLast(':'))
        val path = when (data["path"]) {
            "file" -> tr("با فایل", "as a file")
            "phone" -> tr("روی گوشی", "on the phone")
            else -> tr("زنده", "live")
        }
        val status = when (data["status"] ?: data["outcome"]) {
            "ok", "degraded", "taken_by_app" -> tr("موفق", "done")
            "abandoned", "cancelled" -> tr("لغو شد", "cancelled")
            else -> tr("ناموفق", "failed")
        }
        val details = listOfNotNull(
            data["audio_s"]?.let { tr("ضبط ${num(it)} ثانیه", "recorded $it s") },
            data["heard_s"]?.let { tr("سرور ${num(it)} ثانیه را شنیده بود", "the server had heard $it s") },
            data["finalize_ms"]?.toLongOrNull()?.let {
                val seconds = String.format(java.util.Locale.US, "%.1f", it / 1000.0)
                tr("بعد از رها کردن ${num(seconds)} ثانیه منتظر ماند", "waited $seconds s after letting go")
            },
        )
        return tr("$time — $path، $status", "$time — $path, $status") + "\n" + details.joinToString(" · ")
    }
}
