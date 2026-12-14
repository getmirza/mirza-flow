"""Builds addons/languages/dist/manifest.json from the word lists the app downloads (see DEPLOYING_LANGUAGE_DICTS.md).

Run from fullkeyboard/:  python3 -I addons/scripts/make_dist.py [--rebuild]
Without --rebuild it only rewrites the manifest from dist/files. With --rebuild it first copies the lists that
`./gradlew :addons:languages:<name>:pack:makeDictionary` wrote to dist/build/<name>/raw into dist/files, as
dict-<locale>-<version>.dict (the version is the one already in the manifest; raise it by hand when a list changes).
"""
import hashlib, json, pathlib, shutil, sys

DIST = pathlib.Path(__file__).resolve().parents[1] / "languages" / "dist"
LANGUAGES = {"tr": "turkish", "de": "german", "fr": "french", "ru": "russian", "az": "azerbaijani", "ur": "urdu", "ps": "pashto", "ckb": "sorani"}
BASE = "https://getmirza.ir/app/keyboard-full/packs/"
MANIFEST = DIST / "manifest.json"


def main(rebuild: bool) -> None:
    old = {f["locale"]: f for f in json.loads(MANIFEST.read_text())["files"]} if MANIFEST.exists() else {}
    files = []
    for locale, name in LANGUAGES.items():
        version = old.get(locale, {}).get("version", 1)
        target = DIST / "files" / f"dict-{locale}-{version}.dict"
        built = DIST / "build" / name / "raw" / f"{name}_words_1.dict"
        if rebuild:
            shutil.copyfile(built, target)
        data = target.read_bytes()
        files.append({"locale": locale, "language": name, "name": target.name, "version": version,
                      "size_bytes": len(data), "sha256": hashlib.sha256(data).hexdigest(), "url": BASE + target.name})
    MANIFEST.write_text(json.dumps({"format": 1, "files": files}, indent=2) + "\n")
    for f in files:
        print(f["name"], f["size_bytes"], f["sha256"])


main("--rebuild" in sys.argv)
