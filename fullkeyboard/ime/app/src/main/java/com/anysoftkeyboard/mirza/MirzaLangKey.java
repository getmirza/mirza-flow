package com.anysoftkeyboard.mirza;

import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import androidx.annotation.Nullable;

/**
 * Mirza (owner, 29 Nov, spec ن۲۰): the language key shows a small globe and under it the two languages, «فا | EN»,
 * the language now typed bold and the other one faded. Persian stays first, the order never jumps.
 */
public final class MirzaLangKey {
  private MirzaLangKey() {}

  /** The short name of a language: «فا», «عر», or two capital Latin letters; null when there is none. */
  @Nullable
  static String shortName(@Nullable String locale) {
    if (locale == null || locale.length() < 2) return null;
    final String code = locale.substring(0, 2).toLowerCase(java.util.Locale.ROOT);
    if (code.equals("fa")) return "فا";
    if (code.equals("ar")) return "عر";
    return code.toUpperCase(java.util.Locale.ROOT);
  }

  /**
   * The line under the globe, or null to keep the plain globe (one language only, or a language without a name).
   * Persian and English, the two the owner drew, are shown together whenever both are on, also when the key goes on to
   * a third language; otherwise the language now and the next one. {@code fadedColor} colours the other language.
   */
  @Nullable
  public static CharSequence caption(
      @Nullable String currentLocale,
      @Nullable String[] lettersLocales,
      @Nullable String nextLocale,
      int fadedColor) {
    final String now = shortName(currentLocale);
    if (now == null) return null;
    boolean persianOn = false;
    boolean englishOn = false;
    if (lettersLocales != null) {
      for (String locale : lettersLocales) {
        final String name = shortName(locale);
        persianOn |= "فا".equals(name);
        englishOn |= "EN".equals(name);
      }
    }
    final String other;
    if (now.equals("فا") && englishOn) other = "EN";
    else if (now.equals("EN") && persianOn) other = "فا";
    else other = shortName(nextLocale);
    if (other == null || now.equals(other)) return null;
    final boolean nowFirst = !other.equals("فا");
    final String first = nowFirst ? now : other;
    final String second = nowFirst ? other : now;
    final String text = first + " | " + second;
    final SpannableString caption = new SpannableString(text);
    final int nowStart = nowFirst ? 0 : text.length() - second.length();
    final int otherStart = nowFirst ? text.length() - second.length() : 0;
    caption.setSpan(new StyleSpan(Typeface.BOLD), nowStart, nowStart + now.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    caption.setSpan(
        new ForegroundColorSpan(fadedColor),
        otherStart,
        otherStart + other.length(),
        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    return caption;
  }
}
