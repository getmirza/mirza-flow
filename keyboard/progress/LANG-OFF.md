# Arabic off in settings (owner report, 26 Nov, 1.0.20-alpha21)

Branch `fix/full-keyboard-arabic-off`, from `feature/full-keyboard` at 5d9c3fb.

Owner: "Only Persian and English are switched on in Settings → زبان‌ها, but the keyboard still gives me Arabic."
Screenshot: dark look; Persian and English with a pale track and the thumb at the left; Arabic with a dark track and a
white thumb at the right; the «زبان‌ها» row always said «فارسی، انگلیسی، عربی».

## Cause: what was checked

| Candidate | Result | Evidence |
|---|---|---|
| Language key / hold space / next-keyboard keys use all installed keyboards | No | `KeyboardSwitcher.ensureKeyboardsAreBuilt` reads `getEnabledAddOns()`; the service flushes on any `keyboard_*` pref change (`AnySoftKeyboardRxPrefs.onSharedPreferenceChange`). New service test: Arabic off on the real settings page → 23 switches by key, hold space, cycle, reverse cycle, symbols page: only fa and en, also after a new service start. |
| The switch writes another store than the switcher reads | No | Both go through `AnyApplication.getKeyboardFactory(..)` → `keyboard_<id>` in the default prefs; the emulator's prefs file had `keyboard_141e…=false` after the tap. |
| A default turns Arabic on at start | No (in normal use) | `applyInitialKeyboardDefaults` runs once (`mirza_full_keyboard_defaults_v2`). Emulator: process killed, phone restarted with a PIN (keyboard bound while locked), upgrade 1.0.18 release → owner's 1.0.20 release APK: Arabic never came back. Note: the Arabic pack is `defaultEnabled="true"`, so while the phone is locked after a restart the engine would show Arabic; it is corrected at unlock. |
| The switch's look misleads | Yes, the look | In dark mode "on" was a pale grey100 track with a dark thumb and "off" a darker track with a bright white thumb. The geometry was right (on = thumb at the end, left in RTL), but the colours read the other way round. The owner's screenshot is the "Arabic off" state (reproduced on the emulator in dark mode). |

Not reproduced: the keyboard showing Arabic while the store has it off. The likely history on the phone: the pale/dark look made
the state unclear, so Arabic was on while typing and the screenshot was taken after it was switched off.

## Done

- `MirzaToggle` (shared `dictation/MirzaUi.kt`): on = brand blue track (`primary.main`) in light and dark, white thumb at
  the end; off = grey track with a smaller white thumb at the start (Material style). Also in the voice keyboard's settings.
- «زبان‌ها» row: names the languages that are on (`MirzaLanguages.summary`), read again when the list shows
  (`SettingsSection.liveCaption`, `AccountActivity.refreshCaptions`).
- Tests: `MirzaLanguagesOffTest` (4), row ن۲ in `keyboard/SPEC_TESTS.md`.

## Left

- High contrast is a keys-only setting; the settings pages have no high-contrast look, so nothing to check there.
- The owner's phone check of the new switch look.
