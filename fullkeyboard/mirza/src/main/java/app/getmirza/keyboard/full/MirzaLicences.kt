package app.getmirza.keyboard.full

import android.app.Activity
import android.text.method.LinkMovementMethod
import android.text.util.Linkify
import android.view.View
import app.getmirza.qalam.MirzaTokens
import android.widget.LinearLayout
import app.getmirza.qalam.card
import app.getmirza.qalam.dp
import app.getmirza.qalam.text
import app.getmirza.qalam.tr

/**
 * The keyboard's third-party notices, shown in settings («درباره‌ی کیبورد و مجوزها»; wave 2a review, D3: the Leipzig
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

    val TURKISH = "Turkish word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; " +
        "Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora tur_news_2020_100K and tur_wikipedia_2021_300K. " +
        "What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. " +
        "Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: " +
        "From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), " +
        "https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    val GERMAN = "German word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; " +
        "Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora deu_news_2023_100K and deu_wikipedia_2021_100K. " +
        "What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. " +
        "Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: " +
        "From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), " +
        "https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    val FRENCH = "French word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; " +
        "Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora fra_news_2023_100K and fra_wikipedia_2021_100K. " +
        "What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. " +
        "Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: " +
        "From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), " +
        "https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    val RUSSIAN = "Russian word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; " +
        "Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora rus_news_2023_100K and rus_wikipedia_2021_100K. " +
        "What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. " +
        "Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: " +
        "From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), " +
        "https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    val AZERBAIJANI = "Azerbaijani word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; " +
        "Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora aze_wikipedia_2021_100K and aze_newscrawl_2013_100K. " +
        "What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. " +
        "Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: " +
        "From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), " +
        "https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    val URDU = "Urdu word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; " +
        "Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora urd_wikipedia_2021_100K and urd_newscrawl_2016_100K. " +
        "What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. " +
        "Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: " +
        "From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), " +
        "https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    val PASHTO = "Pashto word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; " +
        "Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora pus_news_2020_100K and pus_wikipedia_2021_10K. " +
        "What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. " +
        "Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: " +
        "From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), " +
        "https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    val SORANI = "Kurdish (Sorani) word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; " +
        "Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora ckb_wikipedia_2021_100K. " +
        "What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. " +
        "Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: " +
        "From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), " +
        "https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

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

    /**
     * The next-word model (owner, 1 Dec 2026: in every build; MIRZA_FORK.md). Its training mix, from the run's own record
     * (a16k.json): leipzig, fineweb (60M words), asr, kamtera questions and answers, maral, comments, multi (60M words),
     * divar (5M words). Its word pieces were learned from a sample that also held subkade subtitles (licence "other").
     */
    val NEXTWORD_LM = "Next-word model (nextword_lm.int8.onnx, nextword_lm_pieces.tsv): a small language model trained by Mirza. " +
        "It holds learned weights and word pieces, not the texts. It learned from: " +
        "Reza2kn/persian-asr-text-2.69M-deduped (Apache License 2.0); " +
        "Maral/conversational-persian-subtitles (Creative Commons Attribution 4.0, CC BY 4.0, https://creativecommons.org/licenses/by/4.0/); " +
        "Kamtera/Persian-conversational-dataset (Apache License 2.0); " +
        "aictsharif/persian-sentiment-comments (Apache License 2.0); " +
        "yeganehmohammadi98/persian-multi-source-corpus (MIT License); " +
        "mohammadkrb/fineweb2-HQ-persian, from HuggingFaceFW/fineweb-2 (Open Data Commons Attribution License, ODC-By v1.0, " +
        "https://opendatacommons.org/licenses/by/1-0/); " +
        "the Leipzig Corpora Collection (fas_newscrawl_2019_1M, fas_wikipedia_2014_1M; CC BY 4.0, see above); " +
        "divarofficial/real_estate_ads (Open Database License, ODbL v1.0, https://opendatacommons.org/licenses/odbl/1-0/). " +
        "Its word pieces were also learned from FarhanFarsi/subkade-persian-subtitles. All are on https://huggingface.co/datasets/ " +
        "except Leipzig. Run on the phone by ONNX Runtime (https://github.com/microsoft/onnxruntime), MIT License."

    /**
     * The English next-word model e1 (owner, 21 Dec 2026): a pack of its own that the phone downloads, never in the
     * APK. Its training mix, from the run's own record (prep.py; ENGLISH_NEXTWORD_LM_PLAN_2026-12.md in the hub).
     */
    val NEXTWORD_LM_EN = "English next-word model (downloaded as the packs language_model_en and language_model_en_pieces): " +
        "a small language model trained by Mirza. It holds learned weights and word pieces, not the texts. It learned from: " +
        "HuggingFaceFW/fineweb, sample 10BT (Open Data Commons Attribution License, ODC-By v1.0, https://opendatacommons.org/licenses/by/1-0/); " +
        "allenai/soda (Creative Commons Attribution 4.0, CC BY 4.0, https://creativecommons.org/licenses/by/4.0/); " +
        "Tatoeba English sentences, https://tatoeba.org (Creative Commons Attribution 2.0 France, CC BY 2.0 FR, " +
        "https://creativecommons.org/licenses/by/2.0/fr/); " +
        "OpenAssistant/oasst1 (Apache License 2.0); " +
        "HuggingFaceTB/everyday-conversations-llama3.1-2k (Apache License 2.0). " +
        "All but Tatoeba are on https://huggingface.co/datasets/. Run on the phone by ONNX Runtime " +
        "(https://github.com/microsoft/onnxruntime), MIT License."

    /** The model's engine is a binary the app ships: its MIT licence needs the copyright and permission notice in full. */
    val ONNX_RUNTIME = "ONNX Runtime (https://github.com/microsoft/onnxruntime), runs the next-word model. MIT License. " +
        "Copyright (c) Microsoft Corporation. " +
        "Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation " +
        "files (the \"Software\"), to deal in the Software without restriction, including without limitation the rights to use, copy, " +
        "modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the " +
        "Software is furnished to do so, subject to the following conditions: " +
        "The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software. " +
        "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE " +
        "WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR " +
        "COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, " +
        "ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE."

    val ENGINE = "Keyboard engine and language packs: AnySoftKeyboard (https://github.com/AnySoftKeyboard/AnySoftKeyboard), " +
        "Apache License 2.0, https://www.apache.org/licenses/LICENSE-2.0"

    val FONT = "Arabic keys: Noto Sans Arabic by the Noto Project, SIL Open Font License 1.1, https://openfontlicense.org"

    val SPANISH = "Spanish word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora spa_wikipedia_2021_100K and spa_news_2023_100K. What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    val ITALIAN = "Italian word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora ita_wikipedia_2021_100K and ita_news_2023_100K. What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    val PORTUGUESE = "Portuguese word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora por_wikipedia_2021_100K and por_news_2023_100K. What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    val DUTCH = "Dutch word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora nld_wikipedia_2021_100K and nld_news_2023_100K. What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    val POLISH = "Polish word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora pol_wikipedia_2021_100K and pol_news_2023_100K. What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    val UKRAINIAN = "Ukrainian word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora ukr_wikipedia_2021_100K and ukr_news_2023_100K. What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    val HINDI = "Hindi word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora hin_wikipedia_2021_100K and hin_news_2022_100K. What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    val INDONESIAN = "Indonesian word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora ind_wikipedia_2021_100K and ind_news_2023_100K. What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    val SWEDISH = "Swedish word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora swe_wikipedia_2021_100K and swe_news_2023_100K. What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    val ROMANIAN = "Romanian word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora ron_wikipedia_2021_100K and ron_news_2022_100K. What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    val CZECH = "Czech word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora ces_wikipedia_2021_100K and ces_news_2023_100K. What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    val GREEK = "Greek word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora ell_wikipedia_2021_100K and ell_news_2023_100K. What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    val HEBREW = "Hebrew word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora heb_wikipedia_2021_100K and heb_news_2020_100K. What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora Collection: From 100 to 200 Languages\", LREC 2012. Licence: Creative Commons Attribution 4.0 (CC BY 4.0), https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download"

    // new-language: notice texts above this line (addons/scripts/new_language.py)

    /** The Persian and English keys' typeface (owner, 4 Dec 2026): Vazirmatn v33.003, Regular and Bold. */
    val VAZIRMATN = "Persian and English keys: Vazirmatn v33.003 (https://github.com/rastikerdar/vazirmatn), " +
        "Copyright 2015 The Vazirmatn Project Authors, SIL Open Font License 1.1, https://openfontlicense.org"

    /** Offline speech to text (alpha73): the model is downloaded, the engine is built into the app (owner accepted the model's GPL, 3 Dec). */
    val RIZEH_ASR = "Offline speech to text: the language packs of Telegram's TinyASR (https://huggingface.co/TelegramMessenger/TinyASR), Apache License 2.0, " +
        "https://www.apache.org/licenses/LICENSE-2.0, downloaded on request; Mirza serves them unpacked and otherwise unchanged. " +
        "The previous Persian model: Shenava Rizeh v1.5 (Reza2kn/Shenava-Rizeh-v1.5, " +
        "https://huggingface.co/Reza2kn/Shenava-Rizeh-v1.5), GPL-3.0-or-later, downloaded on request; Mirza serves an unchanged copy. " +
        "Licence text: https://www.gnu.org/licenses/gpl-3.0.html. " +
        "Both run on tinyasr (https://github.com/dkaraush/tinyasr, commit c2e03f26), Apache License 2.0, " +
        "https://www.apache.org/licenses/LICENSE-2.0, built into the app as libqalam_tinyasr.so. " +
        "Speech detection: Silero VAD (https://github.com/snakers4/silero-vad), MIT License."

    private const val IRANIAN_TEXTS = "Iranian texts (iranian_texts.tsv): original Mirza messages and courtesy phrases, " +
        "published calendar dates, and public-domain classical verses transcribed from Ganjoor (https://ganjoor.net). " +
        "The source is shown beside each verse."

    private const val STICKERS = "Iranian stickers (assets/stickers/): pictures made for Mirza with an image model " +
        "(OpenAI gpt-image-2, 16 Dec 2026). Mirza's own; no third-party artwork."

    private const val AI_ROW = "The AI row (assets/ai_row.json): Mirza's own button labels and command list."

    /**
     * Every data file the app ships, relative to fullkeyboard/, and the notice that covers it. MirzaLicencesTest checks
     * that each shipped data file is here and in the table of MIRZA_FORK.md.
     */
    val DATA_FILES: Map<String, String> = mapOf(
        "mirza/src/main/assets/emoji.tsv" to "UNICODE",
        "mirza/src/main/assets/iranian_texts.tsv" to "IRANIAN_TEXTS",
        "mirza/src/main/assets/stickers" to "STICKERS",
        "mirza/src/main/assets/ai_row.json" to "AI_ROW",
        "mirza/src/main/assets/persian_halfspace.tsv" to "LEIPZIG",
        "mirza/src/main/assets/persian_words.tsv" to "LEIPZIG",
        "mirza/src/main/assets/persian_nextwords.tsv" to "LEIPZIG",
        "mirza/src/main/assets/persian_realwords.tsv" to "LEIPZIG",
        "mirza/src/debug/assets/nextword_lm.int8.onnx" to "NEXTWORD_LM",
        "mirza/src/debug/assets/nextword_lm_pieces.tsv" to "NEXTWORD_LM",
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
        "addons/languages/turkish/pack/dictionary/prebuilt/TurkishPrebuild.xml" to "TURKISH",
        "addons/languages/dist/files/dict-tr-1.dict" to "TURKISH",
        "addons/languages/german/pack/dictionary/prebuilt/GermanPrebuild.xml" to "GERMAN",
        "addons/languages/dist/files/dict-de-1.dict" to "GERMAN",
        "addons/languages/french/pack/dictionary/prebuilt/FrenchPrebuild.xml" to "FRENCH",
        "addons/languages/dist/files/dict-fr-1.dict" to "FRENCH",
        "addons/languages/russian/pack/dictionary/prebuilt/RussianPrebuild.xml" to "RUSSIAN",
        "addons/languages/dist/files/dict-ru-1.dict" to "RUSSIAN",
        "addons/languages/azerbaijani/pack/dictionary/prebuilt/AzerbaijaniPrebuild.xml" to "AZERBAIJANI",
        "addons/languages/dist/files/dict-az-1.dict" to "AZERBAIJANI",
        "addons/languages/sorani/pack/dictionary/prebuilt/SoraniPrebuild.xml" to "SORANI",
        "addons/languages/dist/files/dict-ckb-1.dict" to "SORANI",
        "addons/languages/pashto/pack/dictionary/prebuilt/PashtoPrebuild.xml" to "PASHTO",
        "addons/languages/dist/files/dict-ps-1.dict" to "PASHTO",
        "addons/languages/urdu/pack/dictionary/prebuilt/UrduPrebuild.xml" to "URDU",
        "addons/languages/dist/files/dict-ur-1.dict" to "URDU",
        "addons/languages/spanish/pack/dictionary/prebuilt/SpanishPrebuild.xml" to "SPANISH",
        "addons/languages/dist/files/dict-es-1.dict" to "SPANISH",
        "addons/languages/italian/pack/dictionary/prebuilt/ItalianPrebuild.xml" to "ITALIAN",
        "addons/languages/dist/files/dict-it-1.dict" to "ITALIAN",
        "addons/languages/portuguese/pack/dictionary/prebuilt/PortuguesePrebuild.xml" to "PORTUGUESE",
        "addons/languages/dist/files/dict-pt-1.dict" to "PORTUGUESE",
        "addons/languages/dutch/pack/dictionary/prebuilt/DutchPrebuild.xml" to "DUTCH",
        "addons/languages/dist/files/dict-nl-1.dict" to "DUTCH",
        "addons/languages/polish/pack/dictionary/prebuilt/PolishPrebuild.xml" to "POLISH",
        "addons/languages/dist/files/dict-pl-1.dict" to "POLISH",
        "addons/languages/ukrainian/pack/dictionary/prebuilt/UkrainianPrebuild.xml" to "UKRAINIAN",
        "addons/languages/dist/files/dict-uk-1.dict" to "UKRAINIAN",
        "addons/languages/hindi/pack/dictionary/prebuilt/HindiPrebuild.xml" to "HINDI",
        "addons/languages/dist/files/dict-hi-1.dict" to "HINDI",
        "addons/languages/indonesian/pack/dictionary/prebuilt/IndonesianPrebuild.xml" to "INDONESIAN",
        "addons/languages/dist/files/dict-id-1.dict" to "INDONESIAN",
        "addons/languages/swedish/pack/dictionary/prebuilt/SwedishPrebuild.xml" to "SWEDISH",
        "addons/languages/dist/files/dict-sv-1.dict" to "SWEDISH",
        "addons/languages/romanian/pack/dictionary/prebuilt/RomanianPrebuild.xml" to "ROMANIAN",
        "addons/languages/dist/files/dict-ro-1.dict" to "ROMANIAN",
        "addons/languages/czech/pack/dictionary/prebuilt/CzechPrebuild.xml" to "CZECH",
        "addons/languages/dist/files/dict-cs-1.dict" to "CZECH",
        "addons/languages/greek/pack/dictionary/prebuilt/GreekPrebuild.xml" to "GREEK",
        "addons/languages/dist/files/dict-el-1.dict" to "GREEK",
        "addons/languages/hebrew/pack/dictionary/prebuilt/HebrewPrebuild.xml" to "HEBREW",
        "addons/languages/dist/files/dict-he-1.dict" to "HEBREW",
        // new-language: data files above this line
        "addons/languages/english/pack/dictionary/en_wordlist.combined.gz" to "ENGLISH",
        "addons/languages/english/pack/dictionary/prebuilt/additionals.xml" to "ENGINE",
        "addons/languages/english/pack/dictionary/prebuilt/websites.xml" to "ENGINE",
        "addons/languages/english/pack/dictionary/inputs" to "ENGLISH",
        "addons/languages/english/pack/src/main/res/raw/english_words_1.dict" to "ENGLISH",
        "addons/languages/english/pack/src/main/res/raw/english_words_2.dict" to "ENGLISH",
        "addons/languages/english/pack/src/main/res/xml/english_autotext.xml" to "ENGINE",
    )

    fun section(activity: Activity) = app.getmirza.qalam.SettingsSection(
        tr("درباره‌ی کیبورد و مجوزها", "About and licences"),
        tr("نسخه و مجوز واژه‌نامه، مدل‌ها و قلم", "Licences of the dictionary, models and font"),
        view(activity),
        icon = app.getmirza.qalam.Icon.INFO,
        group = app.getmirza.qalam.SettingsSection.Group.HELP,
    )

    /** One notice: a short Persian heading and line saying what it covers, and its legal text as is (English). */
    data class Notice(val title: String, val line: String, val text: String)

    /** Every notice, in the page's order (owner, 3 Dec: scannable, each with a Persian heading). */
    val notices: List<Notice> get() = listOf(
        Notice(tr("فهرست واژه‌های فارسی", "Persian word lists"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), LEIPZIG),
        Notice(tr("مدل پیشنهاد واژه‌ی بعدی", "Next-word model"), tr("ساخته‌ی میرزا از داده‌های باز؛ نام هر داده و مجوزش", "Made by Mirza from open data; each set and its licence"), NEXTWORD_LM),
        Notice(tr("مدل پیشنهاد واژه‌ی بعدی انگلیسی", "English next-word model"), tr("ساخته‌ی میرزا از داده‌های باز؛ نام هر داده و مجوزش", "Made by Mirza from open data; each set and its licence"), NEXTWORD_LM_EN),
        Notice(tr("اجراکننده‌ی مدل", "Model runtime"), tr("ONNX Runtime از مایکروسافت، مجوز MIT", "ONNX Runtime by Microsoft, MIT"), ONNX_RUNTIME),
        Notice(tr("گفتار به نوشتار بدون اینترنت", "Offline speech to text"), tr("مدل‌های زبان تلگرام و موتور tinyasr، مجوز Apache-2.0؛ مدل قبلی شنوا ریزه ۱٫۵، مجوز GPL-3.0", "Telegram's language models and tinyasr, Apache-2.0; the previous model Shenava Rizeh 1.5, GPL-3.0"), RIZEH_ASR),
        Notice(tr("فهرست واژه‌های انگلیسی", "English word list"), tr("AnySoftKeyboard، MASC و ویکی‌پدیا", "AnySoftKeyboard, MASC and Wikipedia"), ENGLISH),
        Notice(tr("فهرست واژه‌های عربی", "Arabic word list"), tr("lulua، OpenSubtitles و تنزیل", "lulua, OpenSubtitles and Tanzil"), ARABIC),
        Notice(tr("فهرست واژه‌های ترکی استانبولی", "Turkish word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), TURKISH),
        Notice(tr("فهرست واژه‌های آلمانی", "German word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), GERMAN),
        Notice(tr("فهرست واژه‌های فرانسوی", "French word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), FRENCH),
        Notice(tr("فهرست واژه‌های روسی", "Russian word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), RUSSIAN),
        Notice(tr("فهرست واژه‌های ترکی آذربایجانی", "Azerbaijani word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), AZERBAIJANI),
        Notice(tr("فهرست واژه‌های کردی سورانی", "Kurdish (Sorani) word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), SORANI),
        Notice(tr("فهرست واژه‌های پشتو", "Pashto word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), PASHTO),
        Notice(tr("فهرست واژه‌های اردو", "Urdu word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), URDU),
        Notice(tr("فهرست واژه‌های اسپانیایی", "Spanish word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), SPANISH),
        Notice(tr("فهرست واژه‌های ایتالیایی", "Italian word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), ITALIAN),
        Notice(tr("فهرست واژه‌های پرتغالی", "Portuguese word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), PORTUGUESE),
        Notice(tr("فهرست واژه‌های هلندی", "Dutch word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), DUTCH),
        Notice(tr("فهرست واژه‌های لهستانی", "Polish word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), POLISH),
        Notice(tr("فهرست واژه‌های اوکراینی", "Ukrainian word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), UKRAINIAN),
        Notice(tr("فهرست واژه‌های هندی", "Hindi word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), HINDI),
        Notice(tr("فهرست واژه‌های اندونزیایی", "Indonesian word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), INDONESIAN),
        Notice(tr("فهرست واژه‌های سوئدی", "Swedish word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), SWEDISH),
        Notice(tr("فهرست واژه‌های رومانیایی", "Romanian word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), ROMANIAN),
        Notice(tr("فهرست واژه‌های چکی", "Czech word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), CZECH),
        Notice(tr("فهرست واژه‌های یونانی", "Greek word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), GREEK),
        Notice(tr("فهرست واژه‌های عبری", "Hebrew word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), HEBREW),
        // new-language: notices above this line
        Notice(tr("فهرست ایموجی‌ها", "Emoji list"), tr("یونیکد، مجوز Unicode v3", "Unicode, Unicode License v3"), UNICODE),
        Notice(tr("متن‌های ایرانی", "Iranian texts"), tr("پیام‌های خود میرزا و بیت‌ها از گنجور", "Mirza's own messages and verses from Ganjoor"), IRANIAN_TEXTS),
        Notice(tr("استیکرهای ایرانی", "Iranian stickers"), tr("تصویرهای خود میرزا", "Mirza's own pictures"), STICKERS),
        Notice(tr("دکمه‌های هوش مصنوعی", "AI row"), tr("نوشته‌های خود میرزا", "Mirza's own labels"), AI_ROW),
        Notice(tr("موتور کیبورد", "Keyboard engine"), tr("AnySoftKeyboard، مجوز Apache 2.0", "AnySoftKeyboard, Apache 2.0"), ENGINE),
        Notice(tr("قلم عربی کلیدها", "Arabic key font"), tr("Noto Sans Arabic، مجوز SIL OFL 1.1", "Noto Sans Arabic, SIL OFL 1.1"), FONT),
        Notice(tr("قلم فارسی کلیدها", "Persian key font"), tr("Vazirmatn، مجوز SIL OFL 1.1", "Vazirmatn, SIL OFL 1.1"), VAZIRMATN),
    )

    private fun view(activity: Activity): View = activity.card(padV = 4) {
        notices.forEachIndexed { i, n ->
            if (i > 0) addView(app.getmirza.qalam.rowDivider(activity))
            // The legal text as is, left to right and left-aligned (owner, 3 Dec: right-aligned English broke its lines).
            val body = activity.text(n.text, MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply {
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                textDirection = View.TEXT_DIRECTION_LTR
                textAlignment = View.TEXT_ALIGNMENT_GRAVITY
                gravity = android.view.Gravity.LEFT
                autoLinkMask = Linkify.WEB_URLS
                text = n.text
                movementMethod = LinkMovementMethod.getInstance()
                setTextIsSelectable(true)
                visibility = View.GONE
                setPadding(0, 0, 0, activity.dp(12))
            }
            val chevron = app.getmirza.qalam.IconView(activity, app.getmirza.qalam.Icon.CHEVRON_DOWN, MirzaTokens.textSecondary).apply { isClickable = false }
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                minimumHeight = activity.dp(56)
                setPadding(0, activity.dp(8), 0, activity.dp(8))
                isClickable = true
                isFocusable = true
                background = app.getmirza.qalam.pressable(activity)
                contentDescription = "${n.title}. ${n.line}"
                addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    addView(activity.text(n.title, MirzaTokens.Type.subtitle2))
                    addView(activity.text(n.line, MirzaTokens.Type.caption, MirzaTokens.textSecondary))
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(chevron, LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)))
                // The screen reader says whether the notice is open (review of alpha73).
                androidx.core.view.ViewCompat.setStateDescription(this, tr("بسته", "Closed"))
                setOnClickListener {
                    val open = body.visibility != View.VISIBLE
                    body.visibility = if (open) View.VISIBLE else View.GONE
                    chevron.rotation = if (open) 180f else 0f
                    androidx.core.view.ViewCompat.setStateDescription(this, if (open) tr("باز", "Open") else tr("بسته", "Closed"))
                }
            })
            addView(body)
        }
    }
}
