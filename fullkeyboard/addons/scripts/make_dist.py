"""Builds addons/languages/dist/manifest.json from the word lists the app downloads (see DEPLOYING_LANGUAGE_DICTS.md).

Run from fullkeyboard/:  python3 -I addons/scripts/make_dist.py [--rebuild]
It also rewrites the Entry table of MirzaLanguageDicts.kt (size and SHA-256) from the manifest.
Without --rebuild it only rewrites the manifest from dist/files. With --rebuild it first copies the lists that
`./gradlew :addons:languages:<name>:pack:makeDictionary` wrote to dist/build/<name>/raw into dist/files, as
dict-<locale>-<version>.dict (the version is the one already in the manifest; raise it by hand when a list changes).
"""
import hashlib, json, pathlib, re, sys

DIST = pathlib.Path(__file__).resolve().parents[1] / "languages" / "dist"
KT = pathlib.Path(__file__).resolve().parents[2] / "mirza/src/main/java/app/getmirza/keyboard/full/MirzaLanguageDicts.kt"
BASE = "https://getmirza.ir/app/keyboard-full/packs/"
MANIFEST = DIST / "manifest.json"


def languages(old) -> dict:
    """locale -> pack folder, for every pack whose dictionary is downloaded; the manifest's order first, then by locale."""
    found = {}
    for xml in (DIST.parent).glob("*/pack/src/main/res/xml/*_dictionaries.xml"):
        text = xml.read_text(encoding="utf-8")
        if 'downloadedDictionary="true"' in text:
            found[re.search(r'locale="([^"]+)"', text).group(1)] = xml.parts[-7]
    order = list(old) + sorted(set(found) - set(old))
    return {loc: found[loc] for loc in order}


def kotlin_table(files) -> None:
    """Rewrites the Entry rows of MirzaLanguageDicts.ALL from the manifest (keyboard id constant = FOLDER_KEYBOARD_ID)."""
    rows = "".join('        Entry("%s", MirzaFullKeyboardApp.%s_KEYBOARD_ID, %d, %d, "%s"),\n'
                   % (f["locale"], f["language"].upper(), f["version"], f["size_bytes"], f["sha256"]) for f in files)
    src = KT.read_text(encoding="utf-8")
    src = re.sub(r"(    val ALL = listOf\(\n).*?(    \)\n)", lambda m: m.group(1) + rows + m.group(2), src, count=1, flags=re.S)
    KT.write_text(src, encoding="utf-8")


def main(rebuild: bool) -> None:
    old = {f["locale"]: f for f in json.loads(MANIFEST.read_text())["files"]} if MANIFEST.exists() else {}
    LANGUAGES = languages(old)
    files = []
    for locale, name in LANGUAGES.items():
        version = old.get(locale, {}).get("version", 1)
        target = DIST / "files" / f"dict-{locale}-{version}.dict"
        raw = DIST / "build" / name / "raw"
        pieces = sorted(raw.glob(f"{name}_words_*.dict"), key=lambda p: int(p.stem.rsplit("_", 1)[1]))
        if rebuild and pieces:  # a list that was not built here keeps its published file
            # The dictionary build cuts its output into 1 MB pieces (words_1, words_2, ...); the app downloads one file,
            # and the pieces are plain byte slices of it, so joining them in order gives the file back.
            target.write_bytes(b"".join(p.read_bytes() for p in pieces))
        data = target.read_bytes()
        files.append({"locale": locale, "language": name, "name": target.name, "version": version,
                      "size_bytes": len(data), "sha256": hashlib.sha256(data).hexdigest(), "url": BASE + target.name})
    MANIFEST.write_text(json.dumps({"format": 1, "files": files}, indent=2) + "\n")
    kotlin_table(files)
    for f in files:
        print(f["name"], f["size_bytes"], f["sha256"])


main("--rebuild" in sys.argv)
