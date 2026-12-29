package com.anysoftkeyboard.keyboards;

import androidx.annotation.Nullable;
import com.anysoftkeyboard.api.KeyCodes;
import java.util.List;

/**
 * «چیدمان نمادها» (owner, 21 Dec 2026, card «چیدمان صفحه‌ی نمادها»): which symbols sit where on the two symbols pages.
 * {@link #MIRZA} is the page as its XML has it (mirza_symbols_*.xml); another preset writes its symbols into the same
 * frame: the digit row, two rows of ten, a row of seven between the page key and the delete key, and Mirza's bottom row.
 * So the keyboard keeps its height and its key sizes, and the digits, delete and bottom-row keys are the same in every
 * preset. A symbol keeps the long-press it has on Mirza's page when the same page had it.
 *
 * <p>Each row below is read from the owner's screenshots of 21 Dec 2026:
 *
 * <ul>
 *   <li>{@link #SAMSUNG}, Persian letters: Samsung Keyboard's pages «1/2» and «2/2», key for key. No picture of its
 *       pages for English letters is in the set, so those stay Mirza's.
 *   <li>{@link #GOOGLE}: Gboard has one row fewer than the frame. Page 1: Gboard's two symbol rows are the frame's
 *       second and third; the frame's first row is not Gboard's, it holds the symbols of Mirza's page 1 that Gboard's
 *       page 1 does not show. Page 2: Gboard's three rows, under the frame's digit row. The page keys carry Gboard's
 *       labels. Gboard's own bottom rows (its «12 34» number pad key) are not copied.
 * </ul>
 *
 * No picture of the iPhone's symbols pages is in the set, so there is no Apple preset.
 */
public final class MirzaSymbolsPresets {
  public static final int MIRZA = 0;
  public static final int SAMSUNG = 1;
  public static final int GOOGLE = 2;
  /** «دلخواه» (owner, 23 Dec 2026): the person's own arrangement, written over Mirza's page. */
  public static final int CUSTOM = 3;

  /** The symbols of one page: ten, ten and seven. */
  public static final int PAGE_SLOTS = 27;

  /**
   * The person's own pages, in the order of {@link #pageIndex}: each is {@link #PAGE_SLOTS} symbols, or empty for a
   * page left as Mirza's. Set by Mirza's settings, always with a new array.
   */
  public static volatile String[] sCustom = {"", "", "", ""};

  public static int pageIndex(boolean persian, boolean second) {
    return (persian ? 0 : 2) + (second ? 1 : 0);
  }

  // Mirza's own pages as the XML has them: where the person's own arrangement starts from. «؛» is left of «:» on the
  // Persian page (owner, 23 Dec 2026). The signs of arithmetic are side by side on the first row (29 Dec 2026).
  private static final String[] MIRZA_FA_1 = {"+-×÷=/<>[]", "_@#﷼٪^~*()", "«»؛:،!؟"};
  private static final String[] MIRZA_FA_2 = {"`&\\|{}€£¥$", "°•○●□■♤♡◇♧", "☆▪¤'\"¡¿"};
  private static final String[] MIRZA_EN_1 = {"+-×÷=/<>[]", "!@#$%^&*()", "_'\":;,?"};
  private static final String[] MIRZA_EN_2 = {"`~\\|{}€£¥₩", "°•○●□■♤♡◇♧", "☆▪¤«»¡¿"};

  /** The keys before the first symbol row (the digits) and in each symbol row of the frame. */
  private static final int DIGITS = 10;

  private static final int[] ROW_SIZES = {10, 10, 7};

  // Each page: the three symbol rows from the top, then the label of the page key.
  private static final String[] SAMSUNG_FA_1 = {"+×÷=/_<>[]", "!@#﷼٪^&*()", "-'\":؛،؟", "1/2"};
  private static final String[] SAMSUNG_FA_2 = {"`~\\|{}€£¥$", "°•○●□■♤♡◇♧", "☆▪¤«»¡¿", "2/2"};
  private static final String[] GOOGLE_FA_1 = {"×÷=<>[]٪^*", "@#﷼_&-+()٫", "/«»:؛!؟", "=\\<"};
  private static final String[] GOOGLE_FA_2 = {"~`|•√π÷×§Δ", "£¥$¢^°={}\\", "٪©®™✓[]", "؟۳۲۱"};
  private static final String[] GOOGLE_EN_1 = {"×÷=<>[]%^~", "@#$_&-+()/", "*\"':;!?", "=\\<"};
  private static final String[] GOOGLE_EN_2 = {"~`|•√π÷×§Δ", "£¢€¥^°={}\\", "%©®™✓[]", "?123"};

  private MirzaSymbolsPresets() {}

  /** The {@link #PAGE_SLOTS} symbols a preset shows on a page, in reading order of the keys. */
  public static String symbols(int preset, boolean persian, boolean second) {
    if (preset == CUSTOM) {
      final String own = sCustom[pageIndex(persian, second)];
      if (own.length() == PAGE_SLOTS) return own;
    }
    String[] rows = preset == CUSTOM ? null : page(preset, persian, second);
    if (rows == null) {
      rows = persian ? (second ? MIRZA_FA_2 : MIRZA_FA_1) : (second ? MIRZA_EN_2 : MIRZA_EN_1);
    }
    return rows[0] + rows[1] + rows[2];
  }

  /**
   * The rows of a page (three symbol rows, then the page key's label), or null when the page stays as its XML has it.
   *
   * @param persian the letters are Persian (the page is mirza_symbols_fa*)
   * @param second the page is the second one
   */
  @Nullable
  public static String[] page(int preset, boolean persian, boolean second) {
    switch (preset) {
      case SAMSUNG:
        if (!persian) return null;
        return second ? SAMSUNG_FA_2 : SAMSUNG_FA_1;
      case GOOGLE:
        if (persian) return second ? GOOGLE_FA_2 : GOOGLE_FA_1;
        return second ? GOOGLE_EN_2 : GOOGLE_EN_1;
      default:
        return null;
    }
  }

  /**
   * Writes the preset's symbols into a loaded symbols page. A page that is not the frame this class knows is left as it
   * is (false).
   */
  static boolean apply(AnyKeyboard keyboard, int preset, boolean persian, boolean second) {
    final String[] page = page(preset, persian, second);
    final String own = preset == CUSTOM ? sCustom[pageIndex(persian, second)] : "";
    if (page == null && own.length() != PAGE_SLOTS) return false;
    final List<Keyboard.Key> keys = keyboard.getKeys();
    final int pageKey = DIGITS + ROW_SIZES[0] + ROW_SIZES[1];
    final int slots = ROW_SIZES[0] + ROW_SIZES[1] + ROW_SIZES[2];
    if (keys.size() <= pageKey + ROW_SIZES[2] + 1
        || keys.get(pageKey).getPrimaryCode() != KeyCodes.MODE_SYMBOLS
        || keys.get(pageKey + ROW_SIZES[2] + 1).getPrimaryCode() != KeyCodes.DELETE) {
      return false;
    }
    final Keyboard.Key[] slot = new Keyboard.Key[slots];
    for (int i = 0; i < slots; i++) {
      // the page key sits between the second row and the last seven
      final Keyboard.Key key = keys.get(DIGITS + i + (i >= ROW_SIZES[0] + ROW_SIZES[1] ? 1 : 0));
      if (key.getCodesCount() != 1 || key.getPrimaryCode() <= 0) return false;
      slot[i] = key;
    }
    final String symbols = page == null ? own : page[0] + page[1] + page[2];
    if (symbols.length() != slots) return false;

    // What Mirza's page gives each of its symbols: the label (ریال) and the long-press.
    final int[] oldCodes = new int[slots];
    final CharSequence[] oldLabels = new CharSequence[slots];
    final CharSequence[] oldPopups = new CharSequence[slots];
    final int[] oldPopupLayouts = new int[slots];
    for (int i = 0; i < slots; i++) {
      oldCodes[i] = slot[i].getPrimaryCode();
      oldLabels[i] = slot[i].label;
      oldPopups[i] = slot[i].popupCharacters;
      oldPopupLayouts[i] = slot[i].popupResId;
    }
    for (int i = 0; i < slots; i++) {
      final int code = symbols.charAt(i);
      int from = -1;
      for (int j = 0; j < slots && from < 0; j++) if (oldCodes[j] == code) from = j;
      final Keyboard.Key key = slot[i];
      key.mCodes = new int[] {code};
      if (key instanceof AnyKeyboard.AnyKey) {
        ((AnyKeyboard.AnyKey) key).mShiftedCodes = new int[] {code};
      }
      key.label = from >= 0 ? oldLabels[from] : String.valueOf((char) code);
      key.popupCharacters = from >= 0 ? oldPopups[from] : null;
      key.popupResId = from >= 0 ? oldPopupLayouts[from] : 0;
    }
    if (page != null) keys.get(pageKey).label = page[3];
    return true;
  }
}
