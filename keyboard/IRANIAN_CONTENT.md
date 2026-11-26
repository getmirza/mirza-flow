# Iranian texts in the full keyboard: reviewer note (spec ه۳, ه۵; WP I3)

Reader: the owner, before any release. Every text the keyboard can write from this feature is in one file:
`fullkeyboard/mirza/src/main/assets/iranian_texts.tsv` (the built-in copy of the `iranian_texts` content pack,
`keyboard/UPDATES.md` §7). A later pack can change or add texts without an app update; it must pass the same checks
(`MirzaIranianTexts.parse`: every line well formed, texts at most 280 characters, every verse with its source and two
hemistichs, every occasion with a message, every lunar occasion with its days).

## What the person sees

- **Occasion chip (ه۳).** On an occasion's day only, when the keyboard opens, the top bar shows the occasion's name
  and «پیام‌ها» (after the clipboard and update chips). The first key hides it; «بستن» hides it for the rest of that
  day. «پیام‌ها» opens the page on that day's messages; a tap writes one. Settings › تایپ › «مناسبت‌ها» switches it
  off.
- **«شعر و پیام» page (ه۵).** Only on request: «بیشتر» › «شعر و پیام». Tabs: today's occasion (on its day), «شعر»
  (categories: عشق و دوستی، امید، پند، دلتنگی), «تعارف» (سپاس، احوال‌پرسی، پوزش، تبریک، دعوت، خداحافظی، همدردی). A
  tap writes the text at the cursor and the keys come back. A verse is written on two lines in a field that takes
  lines, otherwise as one line with « / »; its source shows under it and is not written.
- **Never:** nothing is offered while typing, nothing in private mode or a sensitive field (password, code, card,
  IBAN, phone, e-mail: no chip and no «شعر و پیام»), and nothing is sent anywhere (no usage event, no text in a report).

## Decisions taken for the owner to check

1. **Which occasions.** Iranian: نوروز (1–4 Farvardin), سیزده‌بدر, چهارشنبه‌سوری (the Tuesday evening before the last
   Wednesday of the year), شب یلدا (30 Azar), روز معلم (12 Ordibehesht), and the days of سعدی, فردوسی/زبان فارسی,
   مولانا, حافظ. Religious, celebrations only: روز مادر (ولادت حضرت فاطمه), روز پدر (ولادت امام علی), مبعث, میلاد امام
   حسین, نیمهٔ شعبان, میلاد امام حسن, عید فطر, میلاد امام رضا, عید قربان, عید غدیر, میلاد پیامبر. **Left out:**
   mourning days (no "congratulations" chip on them), the other Imams' births, national and political days, Mehregan
   and Sepandarmazgan (their dates differ between calendars). Each can be added by a pack.
2. **Lunar days are a table, not computed.** 1405 is from the official calendar (as published on pasoon.ir and
   checked: every lunar month comes out 29 or 30 days). **1406 is provisional:** the official 1406 calendar was not
   found on 26 Nov 2026; the days are from bahesab.ir. rahbordemoaser.ir differs by one day on three of them (میلاد
   امام رضا 30 not 29 Farvardin, روز مادر 29 not 28 Aban, میلاد امام حسن 23 not 22 Bahman). **Action:** when the
   official 1406 calendar is out, publish an `iranian_texts` pack with its days (needs «مستقر کن»).
3. **Tone of the messages.** Written for this feature: short, warm, plain, in written Persian that reads well in a chat
   («دستت درد نکند»، not «دستت درد نکنه»). No religious or political stance beyond naming the occasion; the religious
   messages are plain «… مبارک!» lines. The owner may prefer the spoken form: say so and the file changes.
4. **Verses.** Only classical poets whose work is public domain: حافظ، سعدی، مولانا، فردوسی، خیام. Each line names
   the poet and the work; ghazal numbers are given only for the two that are certain (Hafez 1 and 3). **Please check
   each verse against a critical edition** (for example ganjoor.net) before release; the text was written from
   memory and checked only by reading. Notes:
   - «میازار موری که دانه‌کش است» is Ferdowsi's verse as quoted by Saadi in the Bustan; the source says so.
   - Khayyam's quatrains have a long-debated attribution; two lines that are widely printed under his name were chosen.
   - «بسی رنج بردم…/عجم زنده کردم» was left out: its place in the Shahnameh is disputed.
   - Baba Taher was left out: no couplet whose standard spelling is certain.
5. **Courtesy phrases (تعارف).** Common phrases, written by the agent, neutral; the «همدردی» group is short
   condolence and get-well lines.

## Sources

- Official 1405 calendar, as listed: https://www.pasoon.ir/years/1405
- 1406 (provisional): https://www.bahesab.ir/time/1406/ and, for the differences, https://rahbordemoaser.ir (news 324819)
- Verses: the poets' divans and the Shahnameh (public domain); to check: https://ganjoor.net
