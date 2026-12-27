package app.getmirza.keyboard.full

import app.getmirza.qalam.AppLanguage
import app.getmirza.qalam.DevReport
import app.getmirza.qalam.DevReportData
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

    fun routeName(route: String?): String = when (route) {
        DevReportData.DIRECT -> tr("اصلی", "Main")
        DevReportData.RELAY -> tr("داخل ایران", "In Iran")
        else -> tr("ناشناخته", "Unknown")
    }

    private fun seconds(ms: Long) = num(String.format(java.util.Locale.US, "%.1f", ms / 1000.0))

    /** The servers side by side: the first row and the first cell of every row are names, the rest milliseconds. */
    fun table(routes: List<DevReportData.Samples>): List<List<String>> {
        fun rows(name: String, stats: List<DevReportData.Stat>) = listOf(
            listOf(tr("$name، میانه", "$name, median")) + stats.map { ms(it.medianMs) },
            listOf(tr("$name، بدترین", "$name, worst")) + stats.map { ms(it.worstMs) },
            listOf(tr("$name، ناموفق", "$name, failed")) + stats.map { tr("${num(it.failed)} از ${num(it.tries)}", "${it.failed} of ${it.tries}") },
        )
        return listOf(listOf("") + routes.map { routeName(it.route) }) +
            rows(tr("اتصال تازه", "New connection"), routes.map { DevReportData.stat(it.connectMs) }) +
            rows(tr("رفت‌وبرگشت", "Round trip"), routes.map { DevReportData.stat(it.rttMs) })
    }

    /** What a comparison says, in one sentence; a second one when a VPN was on, because the numbers are its path's. */
    fun verdict(routes: List<DevReportData.Samples>, vpn: Boolean): String {
        if (routes.size != 2) return ""
        val (a, b) = routes
        val said = DevReportData.verdict(a, b)
        val name = routeName(said.route)
        val other = routeName((if (said.route == a.route) b else a).route)
        val gap = num(said.gapMs)
        val sentence = when (said.result) {
            DevReportData.Result.NONE -> tr("هیچ‌کدام از دو سرور جواب نداد.", "Neither server answered.")
            DevReportData.Result.ONLY -> tr("فقط سرور $name جواب داد.", "Only the $name server answered.")
            DevReportData.Result.FEW -> tr("جواب‌های موفق برای مقایسه کم بود؛ دوباره آزمایش کنید.", "Too few answers to compare; test again.")
            DevReportData.Result.CLOSE -> tr("تفاوت دو سرور کم است ($gap میلی‌ثانیه)؛ هیچ‌کدام برتری روشنی ندارد.", "The two servers are close ($gap ms apart); neither is clearly ahead.")
            DevReportData.Result.FASTER -> tr("سرور $name در رفت‌وبرگشت $gap میلی‌ثانیه از سرور $other تندتر است.", "The $name server's round trip is $gap ms shorter than the $other server's.")
        }
        return if (vpn) sentence + " " + tr("فیلترشکن روشن بود؛ این عددها مسیر فیلترشکن را نشان می‌دهند.", "A VPN was on; these numbers are of its path.") else sentence
    }

    /** The conditions of a measurement, without the version (that one is Latin and gets its own line). */
    fun conditions(on: DevReportData.Conditions, times: Int): String = listOf(
        when (on.networkType) {
            "wifi" -> tr("وای‌فای", "Wi-Fi")
            "cellular" -> tr("اینترنت همراه", "Mobile data")
            else -> tr("شبکه‌ی دیگر", "Other network")
        },
        if (on.vpn) tr("با فیلترشکن", "VPN on") else tr("بدون فیلترشکن", "VPN off"),
        tr("${num(times)} بار آزمایش", "$times tests"),
    ).joinToString(" · ")

    /** The kept dictations in a few lines, before their list. */
    fun summary(all: DevReportData.Dictations): String {
        if (all.count == 0) return ""
        val stalls =
            if (all.stallsKnown == 0) tr("گیرکردن ارتباط در این دیکته‌ها شمرده نشده است.", "Stalls of the link were not counted in these.")
            else tr(
                "ارتباط در ${num(all.stalled)} دیکته از ${num(all.stallsKnown)} دیکته‌ای که شمرده شد گیر کرد.",
                "The link stalled in ${all.stalled} of the ${all.stallsKnown} dictations that counted it.",
            )
        val wait = all.wait.medianMs?.let { median ->
            tr(
                "انتظار بعد از رها کردن: میانه ${seconds(median)} ثانیه، بدترین ${seconds(all.wait.worstMs ?: median)} ثانیه.",
                "Wait after letting go: median ${seconds(median)} s, worst ${seconds(all.wait.worstMs ?: median)} s.",
            )
        }
        return listOfNotNull(
            tr(
                "${num(all.count)} دیکته: ${num(all.onPhone)} بار به مدل گوشی افتاد، ${num(all.asFile)} بار با فایل رفت، ${num(all.failed)} بار ناموفق بود.",
                "${all.count} dictations: ${all.onPhone} fell back to the phone's model, ${all.asFile} went as a file, ${all.failed} failed.",
            ),
            stalls,
            wait,
        ).joinToString("\n")
    }

    /**
     * One kept line of [DevReport.record] («MM-dd HH:mm:ss name=value …»); the names of alpha 7 are read too. A test
     * build's line also says the server chosen for it and how often its link stalled.
     */
    fun dictation(line: String): String {
        val parts = line.split(' ')
        val old = mapOf("recorded_s" to "audio_s", "wait_ms" to "finalize_ms")
        val data = parts.drop(2).filter { '=' in it }
            .associate { it.substringBefore('=').let { name -> old[name] ?: name } to it.substringAfter('=') }
        // A test build keeps more than a day's dictations, so its lines (the ones with a version) say the day too.
        val day = if ("version" in data) num(parts[0].replace('-', '/')) + " " else ""
        val time = day + num(parts.getOrElse(1) { "" }.substringBeforeLast(':'))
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
            data["route"]?.let { tr("سرور ${routeName(it)}", "${routeName(it)} server") },
            tr("با بسته‌های کوچک", "in small packets").takeIf { data["transport"] == "packets" },
            data["link_stalls"]?.toIntOrNull()?.takeIf { it > 0 }?.let { tr("ارتباط ${num(it)} بار گیر کرد", "the link stalled $it times") },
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
