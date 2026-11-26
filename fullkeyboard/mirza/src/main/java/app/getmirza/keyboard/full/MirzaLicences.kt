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
        Persian word list, typo-fix table, real-word table, half-space map and next-word table: derived from the Leipzig Corpora
        Collection (Deutscher Wortschatz, Universität Leipzig; Sächsische Akademie der Wissenschaften zu Leipzig;
        InfAI). Corpora: ${LEIPZIG_CORPORA.joinToString(", ")}.
        What was derived: word frequencies and word-pair counts only, turned into scores; the app holds no corpus
        sentences.
        Citation: D. Goldhahn, T. Eckart, U. Quasthoff, "Building Large Monolingual Dictionaries at the Leipzig Corpora
        Collection: From 100 to 200 Languages", LREC 2012.
        Licence: Creative Commons Attribution 4.0 (CC BY 4.0), https://creativecommons.org/licenses/by/4.0/
        Source: https://wortschatz.uni-leipzig.de/en/download (terms: https://wortschatz.uni-leipzig.de/en/usage)
    """.trimIndent().replace("\n", " ")

    val UNICODE = "Emoji list (emoji.tsv): derived from Unicode emoji-test.txt, https://unicode.org/Public/emoji/15.1/emoji-test.txt. " +
        "Copyright © 1991-2023 Unicode, Inc. Licensed under the Unicode License v3, https://www.unicode.org/license.txt. " +
        "Permission is hereby granted, free of charge, to any person obtaining a copy of data files and any associated " +
        "documentation (the \"Data Files\") to deal in the Data Files without restriction, including the rights to use, copy, " +
        "modify, merge, publish, distribute, and/or sell copies of the Data Files, provided that the above copyright notice and " +
        "this permission notice appear in all copies of the Data Files and in the associated documentation. THE DATA FILES ARE " +
        "PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND. Except as contained in this notice, the name of a copyright holder " +
        "shall not be used in advertising or otherwise to promote the sale, use or other dealings in these Data Files without " +
        "prior written authorization of the copyright holder."

    val ENGLISH = "English word list: AnySoftKeyboard's en_wordlist (header: AOSP-style list, version 54, 2014; Apache License 2.0) " +
        "with word-frequency counts from the Manually Annotated Sub-Corpus (MASC) of the Open American National Corpus, " +
        "https://anc.org/data/masc/, Creative Commons Attribution 3.0 United States, https://creativecommons.org/licenses/by/3.0/us/, " +
        "and from Wikipedia text, Creative Commons Attribution-ShareAlike 3.0, https://creativecommons.org/licenses/by-sa/3.0/ " +
        "(authors: Wikipedia contributors). Only words and frequencies are shipped, never corpus text."

    val ARABIC = "Arabic word list: lulua (https://github.com/PromyLOPh/lulua), built from word frequencies of OpenSubtitles 2018 " +
        "(https://opus.nlpl.eu/OpenSubtitles.php), the United Nations Parallel Corpus v1.0 and the Tanzil Quran text " +
        "(Tanzil Project, https://tanzil.net, Creative Commons Attribution 3.0; © Tanzil Project). Only words and frequencies are shipped."

    val ENGINE = "Keyboard engine and language packs: AnySoftKeyboard (https://github.com/AnySoftKeyboard/AnySoftKeyboard), " +
        "Apache License 2.0, https://www.apache.org/licenses/LICENSE-2.0"

    val FONT = "Arabic keys: Noto Sans Arabic by the Noto Project, SIL Open Font License 1.1, https://openfontlicense.org"

    private const val IRANIAN_TEXTS = "Iranian texts (iranian_texts.tsv): original Mirza messages and courtesy phrases, " +
        "published calendar dates, and public-domain classical verses transcribed from Ganjoor (https://ganjoor.net). " +
        "The source is shown beside each verse."

    /**
     * Every data file the app ships, relative to fullkeyboard/, and the notice that covers it. MirzaLicencesTest checks
     * that each shipped data file is here and in the table of MIRZA_FORK.md.
     */
    val DATA_FILES: Map<String, String> = mapOf(
        "mirza/src/main/assets/emoji.tsv" to "UNICODE",
        "mirza/src/main/assets/iranian_texts.tsv" to "IRANIAN_TEXTS",
        "mirza/src/main/assets/persian_halfspace.tsv" to "LEIPZIG",
        "mirza/src/main/assets/persian_words.tsv" to "LEIPZIG",
        "mirza/src/main/assets/persian_nextwords.tsv" to "LEIPZIG",
        "mirza/src/main/assets/persian_realwords.tsv" to "LEIPZIG",
        // Next-letter statistics (A6) from the three word lists below: no words, only letter-after-letter shares.
        "mirza/src/main/assets/touch_bias.tsv" to "LEIPZIG, ENGLISH, ARABIC",
        // پ۱۳ «زبان را اشتباه گرفتم»: common Persian and English words with the other layout's keys (scripts/wronglang.py).
        "mirza/src/main/assets/wrong_language.tsv" to "LEIPZIG, ENGLISH",
        "addons/languages/persian/pack/dictionary/prebuilt/PersianPrebuild.xml" to "LEIPZIG",
        "addons/languages/persian/pack/src/main/res/raw/persian_words_1.dict" to "LEIPZIG",
        "addons/languages/persian/pack/src/main/res/raw/persian_words_2.dict" to "LEIPZIG",
        "addons/languages/persian/pack/src/main/res/xml/persian_autotext.xml" to "ENGINE",
        "addons/languages/arabic/pack/dictionary/lulua.combined.gz" to "ARABIC",
        "addons/languages/arabic/pack/src/main/res/raw/arabic_words_1.dict" to "ARABIC",
        "addons/languages/arabic/pack/src/main/res/raw/arabic_words_2.dict" to "ARABIC",
        "addons/languages/arabic/pack/src/main/res/raw/arabic_words_3.dict" to "ARABIC",
        "addons/languages/arabic/pack/src/main/res/xml/arabic_autotext.xml" to "ENGINE",
        "addons/languages/english/pack/dictionary/en_wordlist.combined.gz" to "ENGLISH",
        "addons/languages/english/pack/dictionary/prebuilt/additionals.xml" to "ENGINE",
        "addons/languages/english/pack/dictionary/prebuilt/websites.xml" to "ENGINE",
        "addons/languages/english/pack/dictionary/inputs" to "ENGLISH",
        "addons/languages/english/pack/src/main/res/raw/english_words_1.dict" to "ENGLISH",
        "addons/languages/english/pack/src/main/res/raw/english_words_2.dict" to "ENGLISH",
        "addons/languages/english/pack/src/main/res/xml/english_autotext.xml" to "ENGINE",
    )

    fun section(activity: Activity) = app.getmirza.qalam.SettingsSection(
        tr("دربارهٔ کیبرد و مجوزها", "About and licences"),
        tr("واژه‌نامه، موتور کیبرد، قلم", "Dictionary, keyboard engine, font"),
        view(activity),
    )

    private fun view(activity: Activity): View = activity.card {
        for (notice in listOf(LEIPZIG, ENGLISH, ARABIC, UNICODE, IRANIAN_TEXTS, ENGINE, FONT)) {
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
