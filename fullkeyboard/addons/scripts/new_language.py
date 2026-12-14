"""Generates the boilerplate of a new full-keyboard language pack from a small JSON spec (see ADDING_A_LANGUAGE.md).

Run from fullkeyboard/:
    python3 -I addons/scripts/new_language.py addons/scripts/language_specs/<name>.json [--words DIR] [--font TTF] [--no-icon]

Writes the pack (`addons/languages/<name>/pack`: gradle files, manifest, receiver, keyboard and dictionary lists, layout,
English and Persian strings, NOTICE, its wordlist.py, status icons) and adds the language to the shared files
(settings.gradle, ime/app/build.gradle, MirzaFullKeyboardApp, MirzaKeysSettings, MirzaLicences, MIRZA_FORK.md and the
language table of MirzaAddedLanguagesTest) at their `new-language:` marker lines. Running it again keeps the ids and does not
add a line twice. `--words DIR` also runs wordlist.py on the corpora found in DIR (Leipzig `<corpus>.tar.gz`).
After it: `./gradlew :addons:languages:<name>:pack:makeDictionary`, then `python3 -I addons/scripts/make_dist.py --rebuild`
(also rewrites the Entry table of MirzaLanguageDicts.kt).

Spec fields: name (folder), locale, icon (status icon text), english, persian, descEn, descFa, layoutNote, digits
("latin" or the language's own ten digits, then Latin), shift (false for scripts without case), rows (3 rows; a key is "q",
["q", "popups"] or ["q", "popups", "shifted"]), start (class a word may begin with), corpora ([[name, weight], ...]), letters (regex class of the language's
letters), single (one-letter words that are kept), size, fold ({"from": "to"} letters folded in the list), apostrophe (words
may hold an inner '), extraInfo (text added to the NOTICE).
"""
import json, pathlib, re, subprocess, sys, unicodedata, uuid
from xml.sax.saxutils import escape

FK = pathlib.Path(__file__).resolve().parents[2]  # fullkeyboard/
LANGS = FK / "addons" / "languages"
KT = FK / "mirza" / "src" / "main" / "java" / "app" / "getmirza" / "keyboard" / "full"
CITATION = ("D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora "
            "Collection: From 100 to 200 Languages\", LREC 2012.")
SUGGESTIONS = ["!", "\\?", ",", "\\\"", "\\'", ":", "(", ")", "-", "/", "\\@", "_"]


def read(p): return pathlib.Path(p).read_text(encoding="utf-8")
def write(p, s):
    p = pathlib.Path(p); p.parent.mkdir(parents=True, exist_ok=True); p.write_text(s, encoding="utf-8")


def insert_before(path, marker, text, once_key):
    """Inserts `text` before the line containing `marker` unless `once_key` is already in the file."""
    s = read(path)
    if once_key in s:
        return
    i = s.index(marker)
    i = s.rfind("\n", 0, i) + 1
    write(path, s[:i] + text + s[i:])


def insert_after_last(path, pattern, text, once_key):
    s = read(path)
    if once_key in s:
        return
    last = [m for m in re.finditer(pattern, s, re.M)][-1]
    write(path, s[:last.end()] + "\n" + text.rstrip("\n") + s[last.end():])


# ---- keys and layout ------------------------------------------------------------------------------------------

def key_of(k):
    if isinstance(k, str): return k, "", ""
    return (k + ["", ""])[:3] if len(k) < 3 else tuple(k)


def is_mark(c): return unicodedata.category(c) in ("Mn", "Mc")


def fmt(x): return ("%.2f" % x).rstrip("0").rstrip(".")


def layout_xml(spec):
    rows = spec["rows"]; shift = spec.get("shift", True)
    cols = max(len(rows[0]), len(rows[1]))
    w = round(100 / cols, 2)
    digits = spec.get("digits", "latin")
    own = "" if digits == "latin" else digits
    seq = list(own) if own else []
    out = []
    n_letter = 0
    for ri, row in enumerate(rows):
        keys = []
        for ki, k in enumerate(row):
            c, pop, sh = key_of(k)
            attrs = ['android:codes="%d"' % ord(c)]
            if sh:
                attrs.append('ask:shiftedCodes="%d"' % ord(sh))
            if is_mark(c): attrs.append('android:keyLabel="◌%s"' % c)
            if sh: attrs.append('ask:shiftedKeyLabel="%s%s"' % ("\u25cc" if is_mark(sh) else "", escape(sh)))
            pre = ""
            if ri < 2 and n_letter < 10:
                d = "1234567890"[n_letter]
                pre = (own[n_letter] if own else "") + d
            if ri < 2: n_letter += 1
            popups = pre + pop
            if popups: attrs.append('android:popupCharacters="%s"' % escape(popups, {'"': "&quot;"}))
            keys.append(attrs)
        n = len(keys)
        row_xml = []
        if ri == 2:
            if shift:
                side = round((100 - n * w) / 2, 2)
                lead = '<Key android:codes="-1" android:keyWidth="%s%%p" android:isModifier="true" android:isSticky="true" android:keyEdgeFlags="left"/>' % fmt(side)
                trail = '<Key android:keyWidth="%s%%p" android:codes="-5" android:keyEdgeFlags="right" android:isRepeatable="true"/>' % fmt(side)
                row_xml += [lead]
            else:
                gap = 0
                trail = '<Key android:keyWidth="%s%%p" android:codes="-5" android:keyEdgeFlags="right" android:isRepeatable="true"/>' % fmt(round(100 - n * w, 2))
        else:
            gap = round((100 - n * w) / 2, 2) if n < cols else 0
            trail = None
        for i, attrs in enumerate(keys):
            a = list(attrs)
            if i == 0 and not (ri == 2 and shift):
                a.insert(0, 'android:keyEdgeFlags="left"')
                if gap > 0.5 and ri != 2: a.insert(0, 'android:horizontalGap="%s%%p"' % fmt(gap))
            if i == n - 1 and trail is None:
                a.append('android:keyEdgeFlags="right"')
            row_xml.append("<Key " + " ".join(a) + "/>")
        if trail: row_xml.append(trail)
        out.append("    <Row>\n" + "\n".join("        " + x for x in row_xml) + "\n    </Row>\n")
    head = ('<?xml version="1.0" encoding="utf-8"?>\n<!--\n  Mirza %s layout: %s (written for Mirza from a standard national layout; '
            'a native speaker should review it). Generated by addons/scripts/new_language.py from language_specs/%s.json.\n-->\n'
            '<Keyboard xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '          xmlns:ask="http://schemas.android.com/apk/res-auto"\n'
            '          android:keyWidth="%s%%p"\n          android:keyHeight="@integer/key_normal_height">\n'
            % (spec["english"], spec["layoutNote"], spec["name"], fmt(w)))
    return head + "\n".join(out) + "</Keyboard>\n"


def letters_of(spec):
    """Every letter reachable on the layout (primary or long press), without digits and punctuation."""
    seen = []
    for row in spec["rows"]:
        for k in row:
            c, pop, sh = key_of(k)
            for ch in c + pop:
                if (ch.isalpha() or is_mark(ch)) and ch not in seen: seen.append(ch)
    return "".join(seen)


def shift_pairs(spec):
    if not spec.get("shift", True): return ""
    pairs = ""
    for row in spec["rows"]:
        for k in row:
            c, pop, sh = key_of(k)
            if sh: pairs += c + sh
    if not pairs:
        c = next(key_of(k)[0] for row in spec["rows"] for k in row if key_of(k)[0] != key_of(k)[0].upper())
        pairs = c + c.upper()
    return pairs


# ---- templates ------------------------------------------------------------------------------------------------

WORDLIST = '''#!/usr/bin/env python3 -I
"""{english} word list for the keyboard from Leipzig Corpora Collection downloads (CC BY 4.0).

Usage (from this folder): python3 -I wordlist.py [--size N] <corpus.tar.gz>=<weight> ...
Writes ../prebuilt/{cls}Prebuild.xml (<w f="1..255">word</w>); the pack build turns it into raw/{name}_words_N.dict.
Words: lower-cased, only the language's letters, 2+ letters (one-letter words only from a short allowed list), seen at least twice.
Score = log scale of the weighted count, 255 = most common.
Generated by addons/scripts/new_language.py from language_specs/{name}.json.
"""
import math, re, sys, tarfile, unicodedata
from collections import defaultdict

WORD = re.compile(r"^{word}$")
FOLD = {fold}
SINGLE = {single}


def norm(s):
    s = unicodedata.normalize("NFC", s.lower())
    for a, b in FOLD.items():
        s = s.replace(a, b)
    return s


def counts(path):
    out = defaultdict(int)
    with tarfile.open(path, "r|gz") as tar:
        for m in tar:
            if m.name.endswith("-words.txt"):
                for raw in tar.extractfile(m):
                    p = raw.decode("utf-8", "replace").rstrip("\\n").split("\\t")
                    if len(p) < 3 or not p[-1].isdigit():
                        continue
                    w = norm(p[1])
                    if WORD.match(w) and (len(w) > 1 or w in SINGLE):
                        out[w] += int(p[-1])
                return out
    raise SystemExit("no -words.txt in " + path)


def main(args):
    size = {size}
    if "--size" in args:
        i = args.index("--size"); size = int(args[i + 1]); args = args[:i] + args[i + 2:]
    total = defaultdict(float)
    for a in args:
        path, weight = a.rsplit("=", 1)
        c = counts(path)
        n = sum(c.values())
        for w, v in c.items():
            if v >= 2:
                total[w] += float(weight) * v / n
    ranked = sorted(total.items(), key=lambda kv: -kv[1])[:size]
    top, floor = ranked[0][1], ranked[-1][1]
    span = math.log(top / floor) or 1
    with open("../prebuilt/{cls}Prebuild.xml", "w", encoding="utf-8") as f:
        f.write('<?xml version="1.0" encoding="utf-8"?>\\n<wordlist>\\n')
        for w, v in ranked:
            f.write('  <w f="%d">%s</w>\\n' % (1 + round(254 * math.log(v / floor) / span), w))
        f.write("</wordlist>\\n")
    print(len(ranked), "words; top:", [w for w, _ in ranked[:10]])


main(sys.argv[1:])
'''

MANIFEST = '''<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <application>
        <receiver
            android:name="com.anysoftkeyboard.languagepack.{name}.PackBroadcastReceiver"
            android:exported="true">
            <intent-filter>
                <action android:name="com.menny.android.anysoftkeyboard.KEYBOARD" />

                <category android:name="android.intent.category.DEFAULT" />
                <category android:name="android.intent.category.ALTERNATIVE" />
                <category android:name="android.intent.category.SELECTED_ALTERNATIVE" />
            </intent-filter>
            <intent-filter>
                <action android:name="com.menny.android.anysoftkeyboard.DICTIONARY" />

                <category android:name="android.intent.category.DEFAULT" />
                <category android:name="android.intent.category.ALTERNATIVE" />
                <category android:name="android.intent.category.SELECTED_ALTERNATIVE" />
            </intent-filter>

            <meta-data
                android:name="com.menny.android.anysoftkeyboard.keyboards"
                android:resource="@xml/{name}_keyboards" />
            <meta-data
                android:name="com.menny.android.anysoftkeyboard.dictionaries"
                android:resource="@xml/{name}_dictionaries" />
        </receiver>
    </application>
</manifest>
'''


def old_id(path, pattern):
    return re.search(pattern, read(path)).group(1) if pathlib.Path(path).exists() else None


def citation_text(spec, corpora):
    names = " and ".join(c for c, _ in corpora)
    return (spec["english"] + " word list: derived from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; "
            "Sächsische Akademie der Wissenschaften zu Leipzig; InfAI), corpora " + names + ". "
            "What was derived: word frequencies only, turned into scores; the app holds no corpus sentences. "
            "Citation: " + CITATION.replace('"', '\\"') + " Licence: Creative Commons Attribution 4.0 (CC BY 4.0), "
            "https://creativecommons.org/licenses/by/4.0/. Source: https://wortschatz.uni-leipzig.de/en/download")


def kt_const(spec): return spec["name"].upper()


def generate(spec, words_dir, font, icon):
    name, loc, cls = spec["name"], spec["locale"], spec["name"].capitalize()
    pack = LANGS / name / "pack"
    res = pack / "src/main/res"
    kid = old_id(res / "values" / f"{name}_pack_strings.xml", r'main_%s_keyboard_id" translatable="false">([^<]+)' % name) or str(uuid.uuid4())
    did = old_id(res / "xml" / f"{name}_dictionaries.xml", r'id="([^"]+)"') or str(uuid.uuid4())
    corpora = spec["corpora"]
    cw = ", ".join("%s (weight %s)" % (c, w) for c, w in corpora)

    write(LANGS / name / "build.gradle", "")
    write(pack / "build.gradle",
          'ext.status_icon_text = "%s"\n\n// The word list is downloaded by the app when the language is switched on (addons/languages/dist).\n'
          'ext.dictionaryDownloaded = true\n\next.dictionaryInputPossibleCharacters = null//"".toCharArray()\n'
          'ext.dictionaryInputAdditionalInnerCharacters = null//"".toCharArray()\n\n'
          'apply from: "$rootDir/addons/gradle/language_pack_lib.gradle"\n' % spec["icon"])
    write(pack / "src/main/AndroidManifest.xml", MANIFEST.format(name=name))
    write(pack / f"src/main/java/com/anysoftkeyboard/languagepack/{name}/PackBroadcastReceiver.kt",
          f"package com.anysoftkeyboard.languagepack.{name}\n\nimport com.anysoftkeyboard.addon.PackBroadcastReceiverBase\n\nopen class PackBroadcastReceiver : PackBroadcastReceiverBase()\n")
    write(res / f"xml/{name}_keyboards.xml",
          '<?xml version="1.0" encoding="UTF-8"?>\n<Keyboards>\n'
          f'    <Keyboard nameResId="@string/{name}_keyboard" iconResId="@drawable/ic_status_{name}"\n'
          f'              layoutResId="@xml/{name}_qwerty" id="@string/main_{name}_keyboard_id"\n'
          f'              defaultDictionaryLocale="{loc}" description="@string/{name}_keyboard_description"\n'
          '              index="1" defaultEnabled="false" />\n</Keyboards>\n')
    write(res / f"xml/{name}_dictionaries.xml",
          '<?xml version="1.0" encoding="UTF-8"?>\n<Dictionaries>\n    <Dictionary\n'
          f'        description="@string/{name}_dictionary_description"\n        downloadedDictionary="true"\n'
          f'        id="{did}"\n        initialSuggestions="@array/{name}_initial_suggestions"\n'
          f'        locale="{loc}"\n        nameResId="@string/{name}_dictionary"\n        type="binary_resource" />\n</Dictionaries>\n')
    write(res / f"xml/{name}_qwerty.xml", layout_xml(spec))
    items = "\n".join("        <item>%s</item>" % s for s in SUGGESTIONS)
    write(res / f"values/{name}_pack_strings.xml",
          '<?xml version="1.0" encoding="utf-8"?>\n<resources xmlns:tools="http://schemas.android.com/tools" tools:ignore="MissingTranslation">\n'
          f'    <string name="{name}_dictionary">{escape(spec["english"])}</string>\n'
          f'    <string name="{name}_dictionary_description">{escape(spec["english"])} word list (Leipzig Corpora Collection, CC BY 4.0)</string>\n'
          f'    <string name="{name}_keyboard">{escape(spec["english"])}</string>\n'
          f'    <string name="{name}_keyboard_description">{escape(spec["descEn"])}</string>\n'
          f'    <string name="main_{name}_keyboard_id" translatable="false">{kid}</string>\n\n'
          f'    <string-array name="{name}_initial_suggestions" translatable="false">\n{items}\n    </string-array>\n</resources>\n')
    write(res / f"values-fa/{name}_pack_strings.xml",
          '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
          f'    <string name="{name}_dictionary">{spec["persian"]}</string>\n'
          f'    <string name="{name}_dictionary_description">فهرست واژه‌های {spec["persian"]} (پیکره‌ی لایپزیگ، CC BY 4.0)</string>\n'
          f'    <string name="{name}_keyboard">{spec["persian"]}</string>\n'
          f'    <string name="{name}_keyboard_description">{escape(spec["descFa"])}</string>\n</resources>\n')
    write(pack / "NOTICE",
          f"{spec['english']} pack (Mirza full keyboard)\n\nLayout: {spec['layoutNote']}, written for Mirza; no third-party layout file.\n"
          f"Word list: dictionary/prebuilt/{cls}Prebuild.xml (words with scores), made by dictionary/tools/wordlist.py from\n"
          f"the Leipzig Corpora Collection downloads {cw}\n"
          "(https://wortschatz.uni-leipzig.de, Deutscher Wortschatz, Universität Leipzig; Sächsische Akademie der Wissenschaften zu\n"
          "Leipzig; InfAI). Licence: Creative Commons Attribution 4.0 (CC BY 4.0), https://creativecommons.org/licenses/by/4.0/\n"
          "Citation: D. Goldhahn, T. Eckart, U. Quasthoff, \"Building Large Monolingual Dictionaries at the Leipzig Corpora\n"
          "Collection: From 100 to 200 Languages\", LREC 2012.\n"
          "Only words and scores are shipped, never corpus sentences. Engine and build tools: AnySoftKeyboard, Apache License 2.0.\n"
          + (spec.get("extraInfo", "") + "\n" if spec.get("extraInfo") else ""))
    word = "[%s]+" % spec["letters"]
    if spec.get("start"):
        word = "[%s][%s]*" % (spec["start"], spec["letters"])
    if spec.get("apostrophe"):
        word = "[%s]+(?:'[%s]+)*" % (spec["letters"], spec["letters"])
    esc = lambda t: "".join("\\u%04x" % ord(ch) if is_mark(ch) else ch for ch in t)
    word = esc(word)
    fold = dict(spec.get("fold", {}))
    if spec.get("apostrophe"):
        fold.update({"’": "'", "ʼ": "'"})
    write(pack / "dictionary/tools/wordlist.py",
          WORDLIST.format(english=spec["english"], cls=cls, name=name, word=word, fold=json.dumps(fold, ensure_ascii=False),
                          single=json.dumps(spec.get("single", ""), ensure_ascii=False), size=spec.get("size", 60000)))
    (pack / "dictionary/prebuilt").mkdir(parents=True, exist_ok=True)
    for d in ("xxxhdpi", "xxhdpi", "xhdpi", "hdpi", "mdpi"):
        (res / f"drawable-{d}").mkdir(parents=True, exist_ok=True)
    if icon and not (res / f"drawable-xxxhdpi/ic_status_{name}.png").exists():
        subprocess.run(["uv", "run", "--quiet", "--with", "pillow", "python", "-I", str(FK / "addons/scripts/generate_status_icon.py"),
                        spec["icon"], name, str(res), font], check=True)

    # shared files
    insert_after_last(FK / "settings.gradle", r"^include ':addons:languages:\w+:pack'$", f"include ':addons:languages:{name}:pack'", f":languages:{name}:pack")
    insert_after_last(FK / "ime/app/build.gradle", r"^    implementation project\(':addons:languages:\w+:pack'\)$",
                      f"    implementation project(':addons:languages:{name}:pack')", f":languages:{name}:pack")
    C = kt_const(spec)
    insert_before(KT / "MirzaFullKeyboardApp.kt", "// new-language: ids above", f'        const val {C}_KEYBOARD_ID = "{kid}"\n', f"{C}_KEYBOARD_ID")
    insert_before(KT / "MirzaKeysSettings.kt", "// new-language: add above",
                  f'        Language(MirzaFullKeyboardApp.{C}_KEYBOARD_ID, "{spec["persian"]}", "{spec["english"]}"),\n', f"{C}_KEYBOARD_ID")
    lic = KT / "MirzaLicences.kt"
    insert_before(lic, "// new-language: notice texts above", f'    val {C} = "' + citation_text(spec, corpora) + '"\n\n', f"val {C} =")
    insert_before(lic, "// new-language: data files above",
                  f'        "addons/languages/{name}/pack/dictionary/prebuilt/{cls}Prebuild.xml" to "{C}",\n'
                  f'        "addons/languages/dist/files/dict-{loc}-1.dict" to "{C}",\n', f"{cls}Prebuild.xml")
    insert_before(lic, "// new-language: notices above",
                  f'        Notice(tr("فهرست واژه‌های {spec["persian"]}", "{spec["english"]} word list"), tr("دانشگاه لایپزیگ، مجوز CC BY 4.0", "Leipzig University, CC BY 4.0"), {C}),\n',
                  f'"{spec["english"]} word list"')
    fork = FK / "MIRZA_FORK.md"
    corp = " and ".join("`%s`" % c for c, _ in corpora)
    wts = " / ".join(str(w) for _, w in corpora)
    row = (f"| `{cls}Prebuild.xml`, `dict-{loc}-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, "
           f"corpora {corp} (weights {wts}; `addons/languages/{name}/pack/dictionary/tools/wordlist.py`), recipe `addons/languages/ADDING_A_LANGUAGE.md` "
           f"(14 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read: it sits behind a bot check) | yes | "
           f"Attribution, citation, licence link (screen: {C}) |")
    insert_after_last(fork, r"^\| `\w+Prebuild\.xml`, `dict-[a-z]+-1\.dict`.*$", row, f"`{cls}Prebuild.xml`")
    test = FK / "mirza/src/test/java/app/getmirza/keyboard/full/MirzaAddedLanguagesTest.kt"
    case = (f'        Case("{name}", "{loc}", MirzaFullKeyboardApp.{C}_KEYBOARD_ID, "{spec["english"]}", {json.dumps(letters_of(spec), ensure_ascii=False)}, '
            f'{json.dumps(shift_pairs(spec), ensure_ascii=False)}, {json.dumps(spec.get("shift", True))}),\n')
    if test.exists(): insert_before(test, "// new-language: cases", case, f'Case("{name}"')

    if words_dir:
        args = [f"{pathlib.Path(words_dir) / (c + '.tar.gz')}={w}" for c, w in corpora]
        subprocess.run(["python3", "-I", "wordlist.py"] + args, cwd=pack / "dictionary/tools", check=True)


def main(argv):
    spec = json.loads(read(argv[0]))
    words = argv[argv.index("--words") + 1] if "--words" in argv else None
    font = argv[argv.index("--font") + 1] if "--font" in argv else str(pathlib.Path.home() / ".local/share/fonts/metric-compat/LiberationSans-Bold.ttf")
    generate(spec, words, font, "--no-icon" not in argv)


if __name__ == "__main__":
    main(sys.argv[1:])
