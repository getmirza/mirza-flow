# Image send matrix (spec ک۶, work package B4)

How the full keyboard sends a screenshot (`MirzaImageSend`): when the field declares image types that include
`image/png` (Android's `EditorInfo.contentMimeTypes`), the keyboard commits the picture into the field
(`commitContent`). Otherwise, or when the app refuses the commit, it opens Android's share sheet with the picture.
The picture is a PNG under the app's own FileProvider (`content://app.getmirza.keyboard.full/shared_media/…`). The
read permission goes with the image commit (or the share intent) only; no lasting grant. The file is deleted one hour
after the send, and older ones are swept each time the keyboard closes.

**Every row below is "not tested on a real phone".** The human gate of B4 is to run this matrix on the owner's phone
and fill in the last column. Expected behaviour comes from what each app declares, as far as it can be known.

| App | Field | What the app declares | Expected path | Source of the expectation | Real phone |
|---|---|---|---|---|---|
| Telegram (`org.telegram.messenger`) | message box | `image/gif`, `image/*`, `image/jpg`, `image/png`, `image/webp` (none while editing a business link or in a live comment) | image commit; Telegram opens its own photo editor with the picture, the person taps send | Telegram's public source, `ChatActivityEnterView.java`, `onCreateInputConnection` (read 26 Nov 2026) | not tested on a real phone |
| WhatsApp (`com.whatsapp`) | message box | not public; Gboard's GIFs and stickers are inserted there, so it declares image types (at least GIF and WebP); PNG not known | image commit if it declares `image/png` or `image/*`; else share sheet | behaviour of other keyboards (no source) | not tested on a real phone |
| Bale (`ir.nasim`) | message box | not public | not known: image commit or share sheet | no source | not tested on a real phone |
| Eitaa (`ir.eitaa.messenger`) | message box | not public; Eitaa is built on Telegram's code, so probably Telegram's list | probably image commit with a photo editor, as Telegram | assumption from its Telegram base | not tested on a real phone |
| Chrome (`com.android.chrome`) | address bar, page text field | address bar: none; web page fields: not known | share sheet in the address bar; web fields not known | — | not tested on a real phone |
| Google Messages (`com.google.android.apps.messaging`) | message box | checked on the emulator, see below | see below | emulator | not tested on a real phone |

## Photo access on the phone (Android 14+)

| Answer to Android's photo question | Expected | Real phone |
|---|---|---|
| «Allow all» | the screenshot card and chip show | not tested on a real phone |
| «Select photos» (selected only) | a short note: full access is needed; no card, no chip; the page does not ask again | not tested on a real phone |
| «Don't allow» | no card, no chip; the page does not ask again | not tested on a real phone |

## Checked on the emulator

See `keyboard/progress/B4.md` for the emulator run (date, what each field declared in `dumpsys input_method`, what
happened on «فرستادن»).

## What to record on the phone

For each app: open a chat, take a screenshot, open the keyboard. Expected: the chip «عکس صفحه» in the top bar.
1. Tap the chip. Write down: the picture went into the chat or the app's editor (image commit), or the share sheet
   opened, or nothing happened.
2. Take another screenshot. Tap the crop button, drag one corner, tap «فرستادن». Write down whether the sent picture is
   the cropped part.
