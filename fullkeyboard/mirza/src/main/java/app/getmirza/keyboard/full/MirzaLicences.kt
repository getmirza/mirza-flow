package app.getmirza.keyboard.full

import android.app.Activity
import android.text.method.LinkMovementMethod
import android.text.util.Linkify
import android.view.View
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.card
import app.getmirza.qalam.text
import app.getmirza.qalam.tr

/**
 * The keyboard's third-party notices, shown in settings («دربارهٔ کیبرد و مجوزها»; wave 2a review, D3: the Leipzig
 * attribution must travel with the app). Same facts as fullkeyboard/MIRZA_FORK.md (MirzaLicencesTest checks both).
 */
object MirzaLicences {
    /** The Leipzig corpora the word data comes from (MIRZA_FORK.md). */
    val LEIPZIG_CORPORA = listOf(
        "pes_community_2017", "pes_wikipedia_2021_1M", "fas_newscrawl_2019_1M", "fas_news_2019_100K",
        "fas_news_2020_100K", "fas_newscrawl_2011_100K",
    )

    val LEIPZIG = """
        Persian word list, typo-fix table, half-space map and next-word table: derived from the Leipzig Corpora
        Collection (Deutscher Wortschatz, Universität Leipzig; Sächsische Akademie der Wissenschaften zu Leipzig;
        InfAI). Corpora: ${LEIPZIG_CORPORA.joinToString(", ")}.
        What was derived: word frequencies and word-pair counts only, turned into scores; the app holds no corpus
        sentences.
        Citation: D. Goldhahn, T. Eckart, U. Quasthoff, "Building Large Monolingual Dictionaries at the Leipzig Corpora
        Collection: From 100 to 200 Languages", LREC 2012.
        Licence: Creative Commons Attribution 4.0 (CC BY 4.0), https://creativecommons.org/licenses/by/4.0/
        Source: https://wortschatz.uni-leipzig.de/en/download (terms: https://wortschatz.uni-leipzig.de/en/usage)
    """.trimIndent().replace("\n", " ")

    val ENGINE = "Keyboard engine and language packs: AnySoftKeyboard (https://github.com/AnySoftKeyboard/AnySoftKeyboard), " +
        "Apache License 2.0, https://www.apache.org/licenses/LICENSE-2.0"

    val FONT = "Arabic keys: Noto Sans Arabic by the Noto Project, SIL Open Font License 1.1, https://openfontlicense.org"

    fun section(activity: Activity) = app.getmirza.qalam.SettingsSection(
        tr("دربارهٔ کیبرد و مجوزها", "About and licences"),
        tr("واژه‌نامه، موتور کیبرد، قلم", "Dictionary, keyboard engine, font"),
        view(activity),
    )

    private fun view(activity: Activity): View = activity.card {
        for (notice in listOf(LEIPZIG, ENGINE, FONT)) {
            addView(activity.text(notice, MirzaTokens.Type.body2).apply {
                textDirection = View.TEXT_DIRECTION_LTR
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                autoLinkMask = Linkify.WEB_URLS
                text = notice
                movementMethod = LinkMovementMethod.getInstance()
                setTextIsSelectable(true)
                setPadding(0, 0, 0, activity.resources.displayMetrics.density.times(12).toInt())
            })
        }
    }
}
