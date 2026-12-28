# Publishing the downloaded word lists (tr, de, fr, ru, az, ur, ps, ckb)

The eight added languages keep their layout in the APK; the word list (`.dict`, 0.4-0.95 MB each, 5.4 MB in all) is
downloaded when the person switches the language on. This file is the checklist to put the lists on the site. Nothing
here has been done yet: no file is uploaded and no site setting changed.

What the app fetches: `https://getmirza.ir/app/keyboard-full/packs/dict-<locale>-<version>.dict`, for example
`.../packs/dict-tr-1.dict`. It checks size and SHA-256 against its own table
(`mirza/src/main/java/app/getmirza/keyboard/full/MirzaLanguageDicts.kt`) and uses nothing else. No manifest is read.

Files in this repo (`addons/languages/dist/`):

- `files/dict-<locale>-<version>.dict`: the lists, committed (3.66 MB).
- `manifest.json`: name, version, size_bytes, sha256 and url of each, written by `addons/scripts/make_dist.py`.
- `build/`: git-ignored output of the Gradle task.

## A. Publish the current lists (nothing changed in the lists)

1. Check that the files match the manifest and the app table. Run in `fullkeyboard/`:
   `python3 -I addons/scripts/make_dist.py` and compare the printed lines with `dist/manifest.json` (no change in git).
2. On `uln`, copy the eight files to the downloads folder of the site (served by the `downloads` container):
   `mkdir -p <mirza>/mirza-web/downloads/keyboard-full/packs` then
   `cp addons/languages/dist/files/dict-*.dict <mirza>/mirza-web/downloads/keyboard-full/packs/`
   (`<mirza>` is the repository root on `uln`; the folder is not in git).
3. Add the nginx rule once to `mirza-web/downloads.conf`, above `location / { return 404; }` (today no `packs/` rule
   exists, so the files would answer 404):
   ```
   location ~ ^/app/keyboard-full/packs/(?<dname>dict-[a-z]{2,3}-[0-9]+\.dict)$ {
       add_header Content-Disposition 'attachment; filename="$dname"';
       add_header X-Content-Type-Options nosniff;
       add_header Cache-Control "public, max-age=31536000, immutable";
       try_files $uri =404;
   }
   ```
   Then reload the container: `docker compose -f mirza-web/compose.yml up -d downloads`. This is a site deploy: it needs
   the owner's «منتشر کن» for the deploy gate (docs/working-agreement.md).
4. Verify from outside, for each file:
   `curl -sI https://getmirza.ir/app/keyboard-full/packs/dict-tr-1.dict` must answer `200` with `Content-Length`
   equal to `size_bytes` in the manifest, and
   `curl -s https://getmirza.ir/app/keyboard-full/packs/dict-tr-1.dict | sha256sum` must equal `sha256` in the manifest.
5. Only then publish an app version that has this change. An older app version still has the lists inside it and never
   asks for them. A new app version asks as soon as a language is switched on, so the files must be live first.

## B. Publish a changed list

1. Rebuild the list: `./gradlew :addons:languages:<name>:pack:makeDictionary` (output in `dist/build/<name>/raw`).
2. Raise `version` of that language in `dist/manifest.json` (and `Entry(...)` in `MirzaLanguageDicts.kt`), then run
   `python3 -I addons/scripts/make_dist.py --rebuild`. The file gets a new name (`dict-tr-2.dict`); a published name
   never changes, so an old app keeps working.
3. Copy the new name's file (step A.2), copy the printed size and SHA-256 into the `Entry(...)` line, and run
   `MirzaLanguageDictsTest` (it keeps the table, the manifest and the files equal).
4. Remove the old `dict-<locale>-<old>.dict` from the site only when no app version asks for it any more.

## Rollback

Delete the files from `packs/`. A language switched on then shows «واژه‌نامه دریافت نشد»; typing works on the
layout alone and the person can tap to try again. Files already on phones stay in use.

## Note on the rule (14 Dec 2026)

Kurdish Sorani has a three-letter code, `dict-ckb-1.dict`. The nginx rule must use `{2,3}` (as written above) or that one file answers 404.

## Files added on 14 Dec 2026 (13 languages)

`dict-es-1`, `it`, `pt`, `nl`, `pl`, `uk`, `hi`, `id`, `sv`, `ro`, `cs`, `el` (1.1 MB, the largest) and `he`, all `-1.dict`, are in
`addons/languages/dist/files`; copy them with step A.2 before an app version that lists them reaches people.
