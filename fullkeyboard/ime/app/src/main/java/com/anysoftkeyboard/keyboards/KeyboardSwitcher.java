/*
 * Copyright (c) 2015 Menny Even-Danan
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.anysoftkeyboard.keyboards;

import static com.anysoftkeyboard.keyboards.Keyboard.KEYBOARD_ROW_MODE_EMAIL;
import static com.anysoftkeyboard.keyboards.Keyboard.KEYBOARD_ROW_MODE_IM;
import static com.anysoftkeyboard.keyboards.Keyboard.KEYBOARD_ROW_MODE_NORMAL;
import static com.anysoftkeyboard.keyboards.Keyboard.KEYBOARD_ROW_MODE_URL;

import android.content.Context;
import android.content.res.Resources;
import android.text.TextUtils;
import android.view.inputmethod.EditorInfo;
import androidx.annotation.IntDef;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.collection.ArrayMap;
import com.anysoftkeyboard.addons.AddOn;
import com.anysoftkeyboard.addons.DefaultAddOn;
import com.anysoftkeyboard.base.utils.Logger;
import com.anysoftkeyboard.ime.InputViewBinder;
import com.anysoftkeyboard.keyboards.AnyKeyboard.HardKeyboardTranslator;
import com.anysoftkeyboard.prefs.RxSharedPrefs;
import com.menny.android.anysoftkeyboard.AnyApplication;
import com.menny.android.anysoftkeyboard.R;
import io.reactivex.disposables.CompositeDisposable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class KeyboardSwitcher {

  public static final int INPUT_MODE_TEXT = 1;
  public static final int INPUT_MODE_SYMBOLS = 2;
  public static final int INPUT_MODE_PHONE = 3;
  public static final int INPUT_MODE_URL = 4;
  public static final int INPUT_MODE_EMAIL = 5;
  public static final int INPUT_MODE_IM = 6;
  public static final int INPUT_MODE_DATETIME = 7;
  public static final int INPUT_MODE_NUMBERS = 8;
  private final CompositeDisposable mDisposable = new CompositeDisposable();
  private boolean mUse16KeysSymbolsKeyboards;
  private boolean mPersistLayoutForPackageId;
  private boolean mCycleOverAllSymbols;
  private boolean mShowPopupForLanguageSwitch;

  @Retention(RetentionPolicy.SOURCE)
  @IntDef({
    INPUT_MODE_TEXT,
    INPUT_MODE_SYMBOLS,
    INPUT_MODE_PHONE,
    INPUT_MODE_URL,
    INPUT_MODE_EMAIL,
    INPUT_MODE_IM,
    INPUT_MODE_DATETIME,
    INPUT_MODE_NUMBERS
  })
  protected @interface InputModeId {}

  private static final String PACKAGE_ID_TO_KEYBOARD_ID_TOKEN = "\\s+->\\s+";
  private static final AnyKeyboard[] EMPTY_AnyKeyboards = new AnyKeyboard[0];
  private static final KeyboardAddOnAndBuilder[] EMPTY_Creators = new KeyboardAddOnAndBuilder[0];
  private static final int SYMBOLS_KEYBOARD_REGULAR_INDEX = 0;
  private static final int SYMBOLS_KEYBOARD_ALT_INDEX = 1;
  private static final int SYMBOLS_KEYBOARD_ALT_NUMBERS_INDEX = 2;
  private static final int SYMBOLS_KEYBOARD_LAST_CYCLE_INDEX = SYMBOLS_KEYBOARD_ALT_NUMBERS_INDEX;
  private static final int SYMBOLS_KEYBOARD_NUMBERS_INDEX = 3;
  private static final int SYMBOLS_KEYBOARD_PHONE_INDEX = 4;
  private static final int SYMBOLS_KEYBOARD_DATETIME_INDEX = 5;
  /** Mirza (owner, 5 Dec): the phone pad's second page, the signs of a phone number. */
  private static final int SYMBOLS_KEYBOARD_PHONE_SYMBOLS_INDEX = 6;
  /** Mirza (owner, 28 Dec 2026): «صفحه‌ی عددی», the big digits on any field; holding «۱۲۳» opens it. */
  private static final int MIRZA_NUMBER_PAGE_INDEX = 7;
  private static final int SYMBOLS_KEYBOARDS_COUNT = 8;
  private static final String TAG = "ASKKbdSwitcher";
  @NonNull private final KeyboardSwitchedListener mKeyboardSwitchedListener;
  @NonNull private final Context mContext;
  // this will hold the last used keyboard ID per app's package ID
  private final ArrayMap<String, CharSequence> mAlphabetKeyboardIndexByPackageId = new ArrayMap<>();
  private final KeyboardDimens mKeyboardDimens;
  private final DefaultAddOn mDefaultAddOn;
  @Nullable private InputViewBinder mInputView;
  @Keyboard.KeyboardRowModeId private int mKeyboardRowMode;
  private int mLastSelectedSymbolsKeyboard = SYMBOLS_KEYBOARD_REGULAR_INDEX;
  @NonNull @VisibleForTesting protected AnyKeyboard[] mSymbolsKeyboardsArray = EMPTY_AnyKeyboards;
  @NonNull @VisibleForTesting protected AnyKeyboard[] mAlphabetKeyboards = EMPTY_AnyKeyboards;
  @NonNull private KeyboardAddOnAndBuilder[] mAlphabetKeyboardsCreators = EMPTY_Creators;
  // this flag will be used for inputs which require specific layout
  // thus disabling the option to move to another layout
  private boolean mKeyboardLocked = false;
  private int mLastSelectedKeyboardIndex = 0;
  private boolean mAlphabetMode = true;
  @Nullable private EditorInfo mLastEditorInfo;
  private String mInternetInputLayoutId;
  private int mInternetInputLayoutIndex;

  /** This field will be used to map between requested mode, and enabled mode. */
  @Keyboard.KeyboardRowModeId
  private final int[] mRowModesMapping =
      new int[] {
        Keyboard.KEYBOARD_ROW_MODE_NONE,
        Keyboard.KEYBOARD_ROW_MODE_NORMAL,
        Keyboard.KEYBOARD_ROW_MODE_IM,
        Keyboard.KEYBOARD_ROW_MODE_URL,
        Keyboard.KEYBOARD_ROW_MODE_EMAIL,
        Keyboard.KEYBOARD_ROW_MODE_PASSWORD
      };

  public KeyboardSwitcher(@NonNull KeyboardSwitchedListener ime, @NonNull Context context) {
    mDefaultAddOn = new DefaultAddOn(context, context);
    mKeyboardSwitchedListener = ime;
    mContext = context;
    final Resources res = mContext.getResources();
    mKeyboardDimens =
        new KeyboardDimens() {

          @Override
          public int getSmallKeyHeight() {
            return res.getDimensionPixelOffset(R.dimen.default_key_half_height);
          }

          @Override
          public float getRowVerticalGap() {
            return res.getDimensionPixelOffset(R.dimen.default_key_vertical_gap);
          }

          @Override
          public int getNormalKeyHeight() {
            return res.getDimensionPixelOffset(R.dimen.default_key_height);
          }

          @Override
          public int getLargeKeyHeight() {
            return res.getDimensionPixelOffset(R.dimen.default_key_tall_height);
          }

          @Override
          public int getKeyboardMaxWidth() {
            final int box = com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase.sMirzaBoxWidth;
            return box > 0 ? box : mContext.getResources().getDisplayMetrics().widthPixels;
          }

          @Override
          public float getKeyHorizontalGap() {
            return res.getDimensionPixelOffset(R.dimen.default_key_horizontal_gap);
          }

          @Override
          public float getPaddingBottom() {
            return res.getDimensionPixelOffset(R.dimen.default_paddingBottom);
          }
        };
    mKeyboardRowMode = KEYBOARD_ROW_MODE_NORMAL;
    // loading saved package-id from prefs
    loadKeyboardAppMapping();

    final RxSharedPrefs prefs = AnyApplication.prefs(mContext);
    mDisposable.add(
        prefs
            .getString(
                R.string.settings_key_layout_for_internet_fields,
                R.string.settings_default_keyboard_id)
            .asObservable()
            .subscribe(
                keyboardId -> {
                  mInternetInputLayoutId = keyboardId;
                  mInternetInputLayoutIndex = findIndexOfInternetInputLayout();
                }));
    mDisposable.add(
        prefs
            .getBoolean(
                R.string.settings_key_support_keyboard_type_state_row_type_2,
                R.bool.settings_default_true)
            .asObservable()
            .subscribe(
                enabled ->
                    mRowModesMapping[Keyboard.KEYBOARD_ROW_MODE_IM] =
                        enabled
                            ? Keyboard.KEYBOARD_ROW_MODE_IM
                            : Keyboard.KEYBOARD_ROW_MODE_NORMAL));
    mDisposable.add(
        prefs
            .getBoolean(
                R.string.settings_key_support_keyboard_type_state_row_type_3,
                R.bool.settings_default_true)
            .asObservable()
            .subscribe(
                enabled ->
                    mRowModesMapping[Keyboard.KEYBOARD_ROW_MODE_URL] =
                        enabled
                            ? Keyboard.KEYBOARD_ROW_MODE_URL
                            : Keyboard.KEYBOARD_ROW_MODE_NORMAL));
    mDisposable.add(
        prefs
            .getBoolean(
                R.string.settings_key_support_keyboard_type_state_row_type_4,
                R.bool.settings_default_true)
            .asObservable()
            .subscribe(
                enabled ->
                    mRowModesMapping[Keyboard.KEYBOARD_ROW_MODE_EMAIL] =
                        enabled
                            ? Keyboard.KEYBOARD_ROW_MODE_EMAIL
                            : Keyboard.KEYBOARD_ROW_MODE_NORMAL));
    mDisposable.add(
        prefs
            .getBoolean(
                R.string.settings_key_support_keyboard_type_state_row_type_5,
                R.bool.settings_default_true)
            .asObservable()
            .subscribe(
                enabled ->
                    mRowModesMapping[Keyboard.KEYBOARD_ROW_MODE_PASSWORD] =
                        enabled
                            ? Keyboard.KEYBOARD_ROW_MODE_PASSWORD
                            : Keyboard.KEYBOARD_ROW_MODE_NORMAL));
    mDisposable.add(
        prefs
            .getBoolean(
                R.string.settings_key_use_16_keys_symbols_keyboards,
                R.bool.settings_default_use_16_keys_symbols_keyboards)
            .asObservable()
            .subscribe(enabled -> mUse16KeysSymbolsKeyboards = enabled));
    mDisposable.add(
        prefs
            .getBoolean(
                R.string.settings_key_persistent_layout_per_package_id,
                R.bool.settings_default_persistent_layout_per_package_id)
            .asObservable()
            .subscribe(enabled -> mPersistLayoutForPackageId = enabled));
    mDisposable.add(
        prefs
            .getBoolean(
                R.string.settings_key_cycle_all_symbols, R.bool.settings_default_cycle_all_symbols)
            .asObservable()
            .subscribe(enabled -> mCycleOverAllSymbols = enabled));
    mDisposable.add(
        prefs
            .getBoolean(
                R.string.settings_key_lang_key_shows_popup,
                R.bool.settings_default_lang_key_shows_popup)
            .asObservable()
            .subscribe(enabled -> mShowPopupForLanguageSwitch = enabled));
  }

  @Keyboard.KeyboardRowModeId
  private int getKeyboardMode(EditorInfo attr) {
    if (attr == null) return KEYBOARD_ROW_MODE_NORMAL;

    int variation = attr.inputType & EditorInfo.TYPE_MASK_VARIATION;

    switch (variation) {
      case EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS:
      case EditorInfo.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS:
        return returnModeIfEnabled(KEYBOARD_ROW_MODE_EMAIL);
      case EditorInfo.TYPE_TEXT_VARIATION_URI:
        return returnModeIfEnabled(KEYBOARD_ROW_MODE_URL);
      case EditorInfo.TYPE_TEXT_VARIATION_SHORT_MESSAGE:
      case EditorInfo.TYPE_TEXT_VARIATION_EMAIL_SUBJECT:
      case EditorInfo.TYPE_TEXT_VARIATION_LONG_MESSAGE:
        return returnModeIfEnabled(KEYBOARD_ROW_MODE_IM);
      case EditorInfo.TYPE_TEXT_VARIATION_PASSWORD:
      case EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD:
      case EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD:
        return returnModeIfEnabled(Keyboard.KEYBOARD_ROW_MODE_PASSWORD);
      default:
        return KEYBOARD_ROW_MODE_NORMAL;
    }
  }

  @Keyboard.KeyboardRowModeId
  private int returnModeIfEnabled(@Keyboard.KeyboardRowModeId int modeId) {
    return mRowModesMapping[modeId];
  }

  public void setInputView(@NonNull InputViewBinder inputView) {
    mInputView = inputView;
    flushKeyboardsCache();
  }

  @NonNull
  private AnyKeyboard getSymbolsKeyboard(int keyboardIndex) {
    ensureKeyboardsAreBuilt();
    // Mirza (owner, 24 Nov): Persian letters get Samsung-like Persian symbols («، ؛ ؟», Persian digits, five rows).
    final boolean persian = mirzaLettersArePersian();
    // the space bar names the letters' language, so a page is built again when that language changes
    final String language = persian ? "فارسی" : mirzaLettersName();
    // Mirza (owner, 29 Nov, spec ع۶): with Persian digits on the letters the symbols page shows English ones first.
    final boolean swapDigits = persian && sMirzaSymbolsLatinDigits;
    // Mirza (owner, 21 Dec 2026): «چیدمان نمادها»; a page is built again when the preset changes.
    final int preset = sMirzaSymbolsPreset;
    final String pages =
        language
            + (swapDigits ? "/latin" : "")
            + "/"
            + preset
            + (preset == MirzaSymbolsPresets.CUSTOM
                ? String.join("/", MirzaSymbolsPresets.sCustom)
                : "");
    if (!pages.equals(mMirzaSymbolsLanguage)) {
      mMirzaSymbolsLanguage = pages;
      mSymbolsKeyboardsArray[SYMBOLS_KEYBOARD_REGULAR_INDEX] = null;
      mSymbolsKeyboardsArray[SYMBOLS_KEYBOARD_ALT_INDEX] = null;
      mSymbolsKeyboardsArray[MIRZA_CODE_INDEX] = null;
      mSymbolsKeyboardsArray[MIRZA_NUMBER_PAGE_INDEX] = null; // its letters key names the language
    }
    AnyKeyboard keyboard = mSymbolsKeyboardsArray[keyboardIndex];
    // Mirza (owner, 29 Nov): a number pad built before the keyboard view knew its width (a phone field opened as the
    // keyboard started) took the screen's width and ran past the right edge; it is built again at the view's width.
    if (keyboard != null
        && keyboardIndex >= SYMBOLS_KEYBOARD_NUMBERS_INDEX
        && mInputView != null
        && keyboard.mDisplayWidth != mInputView.getThemedKeyboardDimens().getKeyboardMaxWidth()) {
      keyboard = null;
    }

    // Mirza (owner, 27 Nov): English (and Arabic) letters get the same rows with English digits and punctuation.
    final int mirzaLayout =
        keyboardIndex == SYMBOLS_KEYBOARD_REGULAR_INDEX
            ? (persian ? R.xml.mirza_symbols_fa : R.xml.mirza_symbols_en)
            : keyboardIndex == SYMBOLS_KEYBOARD_ALT_INDEX
                ? (persian ? R.xml.mirza_symbols_fa_alt : R.xml.mirza_symbols_en_alt)
                : keyboardIndex == MIRZA_CODE_INDEX ? R.xml.mirza_symbols_code : 0;
    if ((keyboard == null || keyboard.getKeyboardMode() != mKeyboardRowMode) && mirzaLayout != 0) {
      keyboard =
          createGenericKeyboard(
              mDefaultAddOn,
              mContext,
              mirzaLayout,
              mirzaLayout,
              // the space bar shows the language, like the letters (Samsung)
              language,
              keyboardIndex == MIRZA_CODE_INDEX
                  ? MIRZA_CODE_PAGE_ID
                  : (persian ? "mirza_symbols_fa" : "mirza_symbols_en")
                      + (keyboardIndex == SYMBOLS_KEYBOARD_REGULAR_INDEX ? "" : "_alt"),
              mKeyboardRowMode);
      mSymbolsKeyboardsArray[keyboardIndex] = keyboard;
      mLastSelectedSymbolsKeyboard = keyboardIndex;
      keyboard.loadKeyboard(
          (mInputView != null) ? mInputView.getThemedKeyboardDimens() : mKeyboardDimens);
      if (keyboardIndex != MIRZA_CODE_INDEX) {
        MirzaSymbolsPresets.apply(
            keyboard, preset, persian, keyboardIndex == SYMBOLS_KEYBOARD_ALT_INDEX);
      }
      if (swapDigits && keyboardIndex != MIRZA_CODE_INDEX) mirzaSwapDigits(keyboard);
      mKeyboardSwitchedListener.onSymbolsKeyboardSet(keyboard);
    } else if (keyboard == null || keyboard.getKeyboardMode() != mKeyboardRowMode) {
      switch (keyboardIndex) {
        case SYMBOLS_KEYBOARD_REGULAR_INDEX:
          if (mUse16KeysSymbolsKeyboards) {
            keyboard =
                createGenericKeyboard(
                    mDefaultAddOn,
                    mContext,
                    R.xml.symbols_16keys,
                    R.xml.symbols,
                    mContext.getString(R.string.symbols_keyboard),
                    "symbols_keyboard",
                    mKeyboardRowMode);
          } else {
            keyboard =
                createGenericKeyboard(
                    mDefaultAddOn,
                    mContext,
                    R.xml.symbols,
                    R.xml.symbols,
                    mContext.getString(R.string.symbols_keyboard),
                    "symbols_keyboard",
                    mKeyboardRowMode);
          }
          break;
        case SYMBOLS_KEYBOARD_ALT_INDEX:
          if (mUse16KeysSymbolsKeyboards) {
            keyboard =
                createGenericKeyboard(
                    mDefaultAddOn,
                    mContext,
                    R.xml.symbols_alt_16keys,
                    R.xml.symbols_alt,
                    mContext.getString(R.string.symbols_alt_keyboard),
                    "alt_symbols_keyboard",
                    mKeyboardRowMode);
          } else {
            keyboard =
                createGenericKeyboard(
                    mDefaultAddOn,
                    mContext,
                    R.xml.symbols_alt,
                    R.xml.symbols_alt,
                    mContext.getString(R.string.symbols_alt_keyboard),
                    "alt_symbols_keyboard",
                    mKeyboardRowMode);
          }
          break;
        case SYMBOLS_KEYBOARD_ALT_NUMBERS_INDEX:
          keyboard =
              createGenericKeyboard(
                  mDefaultAddOn,
                  mContext,
                  R.xml.simple_alt_numbers,
                  R.xml.simple_alt_numbers,
                  mContext.getString(R.string.symbols_alt_num_keyboard),
                  "alt_numbers_symbols_keyboard",
                  mKeyboardRowMode);
          break;
        case SYMBOLS_KEYBOARD_PHONE_INDEX:
          keyboard =
              createGenericKeyboard(
                  mDefaultAddOn,
                  mContext,
                  R.xml.simple_phone,
                  R.xml.simple_phone,
                  mContext.getString(R.string.symbols_phone_keyboard),
                  "phone_symbols_keyboard",
                  mKeyboardRowMode);
          break;
        case SYMBOLS_KEYBOARD_PHONE_SYMBOLS_INDEX:
          keyboard =
              createGenericKeyboard(
                  mDefaultAddOn,
                  mContext,
                  R.xml.simple_phone_symbols,
                  R.xml.simple_phone_symbols,
                  mContext.getString(R.string.symbols_phone_keyboard),
                  MIRZA_PHONE_SYMBOLS_ID,
                  mKeyboardRowMode);
          break;
        case SYMBOLS_KEYBOARD_NUMBERS_INDEX:
          keyboard =
              createGenericKeyboard(
                  mDefaultAddOn,
                  mContext,
                  R.xml.simple_numbers,
                  R.xml.simple_numbers,
                  mContext.getString(R.string.symbols_numbers_keyboard),
                  "numbers_symbols_keyboard",
                  mKeyboardRowMode);
          break;
        case MIRZA_NUMBER_PAGE_INDEX:
          keyboard =
              createGenericKeyboard(
                  mDefaultAddOn,
                  mContext,
                  R.xml.mirza_number_page,
                  R.xml.mirza_number_page,
                  mContext.getString(R.string.symbols_numbers_keyboard),
                  MIRZA_NUMBER_PAGE_ID,
                  mKeyboardRowMode);
          break;
        case SYMBOLS_KEYBOARD_DATETIME_INDEX:
          keyboard =
              createGenericKeyboard(
                  mDefaultAddOn,
                  mContext,
                  R.xml.simple_datetime,
                  R.xml.simple_datetime,
                  mContext.getString(R.string.symbols_time_keyboard),
                  "datetime_symbols_keyboard",
                  mKeyboardRowMode);
          break;
        default:
          throw new IllegalArgumentException("Unknown keyboardIndex " + keyboardIndex);
      }
      mSymbolsKeyboardsArray[keyboardIndex] = keyboard;
      mLastSelectedSymbolsKeyboard = keyboardIndex;
      final KeyboardDimens dimens =
          (mInputView != null) ? mInputView.getThemedKeyboardDimens() : mKeyboardDimens;
      // Mirza (owner, 29 Nov): a number pad is one keypad, its keys touching edge to edge and filling the width.
      final boolean pad = keyboardIndex >= SYMBOLS_KEYBOARD_NUMBERS_INDEX;
      keyboard.loadKeyboard(pad ? mirzaNoGaps(dimens) : dimens);
      if (pad) mirzaFillRows(keyboard);
      if (persian && keyboardIndex == MIRZA_NUMBER_PAGE_INDEX) {
        for (Keyboard.Key key : keyboard.getKeys()) {
          if (key.getPrimaryCode() == com.anysoftkeyboard.api.KeyCodes.KEYBOARD_MODE_CHANGE) key.label = "اب";
        }
      }
      mKeyboardSwitchedListener.onSymbolsKeyboardSet(keyboard);
    }

    // Mirza: symbols take the height of the letters last shown (owner, 24 Nov: the height never changes).
    if (mLastSelectedKeyboardIndex < mAlphabetKeyboards.length) {
      final AnyKeyboard letters = mAlphabetKeyboards[mLastSelectedKeyboardIndex];
      if (letters != null && letters.getHeight() > 0) {
        keyboard.mirzaStretchToHeight(letters.getHeight());
      }
    }
    return keyboard;
  }

  @Nullable private String mMirzaSymbolsLanguage;

  /**
   * Mirza «عدد روی حروف» (owner, 29 Nov, spec ع۶): true when the Persian letters show Persian digits, so the Persian
   * symbols pages swap theirs (English digits on page 1, Persian on page 2). Set by MirzaLetterDigits.
   */
  public static volatile boolean sMirzaSymbolsLatinDigits = true;

  /** Mirza: «چیدمان نمادها», one of {@link MirzaSymbolsPresets}; set by Mirza's settings. */
  public static volatile int sMirzaSymbolsPreset = MirzaSymbolsPresets.MIRZA;

  /** The language the language key goes to next, for its «فا | EN» line (owner, 29 Nov, spec ن۲۰). */
  @Nullable public static volatile String sMirzaNextLettersLocale;

  /** The language of the letters now shown, or the letters a symbols page came from (owner, 5 Dec: the key's line on every page). */
  @Nullable public static volatile String sMirzaCurrentLettersLocale;

  /** The languages that are on, in order (same use). */
  @Nullable public static volatile String[] sMirzaLettersLocales;

  /** The Mirza number pads: phone, number and date-time (one keypad, no gaps; owner, 29 Nov). */
  public static boolean isMirzaPad(@Nullable AnyKeyboard keyboard) {
    if (keyboard == null) return false;
    final String id = keyboard.getKeyboardId();
    return "phone_symbols_keyboard".equals(id)
        || "numbers_symbols_keyboard".equals(id)
        || "datetime_symbols_keyboard".equals(id)
        || MIRZA_PHONE_SYMBOLS_ID.equals(id)
        || MIRZA_NUMBER_PAGE_ID.equals(id);
  }

  /** The phone pad's second page (owner, 5 Dec). */
  public static final String MIRZA_PHONE_SYMBOLS_ID = "phone_more_symbols_keyboard";

  /**
   * Mirza (owner, 5 Dec): on a phone field's pad, the side key and «123» flip between the digits and the signs page.
   * The pad is locked to the field, so the flip is its own step. False when the current keyboard is not that pad.
   */
  private boolean mirzaFlipPhonePage(EditorInfo currentEditorInfo) {
    if (!mKeyboardLocked || isAlphabetMode()) return false;
    final int next;
    if (mLastSelectedSymbolsKeyboard == SYMBOLS_KEYBOARD_PHONE_INDEX) {
      next = SYMBOLS_KEYBOARD_PHONE_SYMBOLS_INDEX;
    } else if (mLastSelectedSymbolsKeyboard == SYMBOLS_KEYBOARD_PHONE_SYMBOLS_INDEX) {
      next = SYMBOLS_KEYBOARD_PHONE_INDEX;
    } else {
      return false;
    }
    mLastSelectedSymbolsKeyboard = next;
    final AnyKeyboard current = getSymbolsKeyboard(next);
    current.setImeOptions(mContext.getResources(), currentEditorInfo);
    mKeyboardSwitchedListener.onSymbolsKeyboardSet(current);
    return true;
  }

  /** The last key of each row reaches the right edge (the percentages leave a pixel or two of rounding). */
  private static void mirzaFillRows(AnyKeyboard keyboard) {
    final java.util.Map<Integer, Keyboard.Key> last = new java.util.HashMap<>();
    for (Keyboard.Key key : keyboard.getKeys()) {
      final Keyboard.Key seen = last.get(key.y);
      if (seen == null || key.x > seen.x) last.put(key.y, key);
    }
    for (Keyboard.Key key : last.values()) {
      key.width = Math.max(key.width, keyboard.mDisplayWidth - key.x);
    }
  }

  /** [dimens] with no gap between keys or rows: the number pads (owner, 29 Nov: "one whole keypad"). */
  private static KeyboardDimens mirzaNoGaps(final KeyboardDimens dimens) {
    return new KeyboardDimens() {
      @Override
      public int getKeyboardMaxWidth() {
        return dimens.getKeyboardMaxWidth();
      }

      @Override
      public float getKeyHorizontalGap() {
        return 0;
      }

      @Override
      public float getRowVerticalGap() {
        return 0;
      }

      @Override
      public int getNormalKeyHeight() {
        return dimens.getNormalKeyHeight();
      }

      @Override
      public int getSmallKeyHeight() {
        return dimens.getSmallKeyHeight();
      }

      @Override
      public int getLargeKeyHeight() {
        return dimens.getLargeKeyHeight();
      }

      @Override
      public float getPaddingBottom() {
        return dimens.getPaddingBottom();
      }
    };
  }

  /** Each digit key types the other shape; its long press offers the shape it had («۲» → «2», long press «۲²»). */
  private static void mirzaSwapDigits(AnyKeyboard keyboard) {
    for (Keyboard.Key key : keyboard.getKeys()) {
      final int code = key.getPrimaryCode();
      final int other;
      if (code >= '0' && code <= '9') other = 0x6F0 + (code - '0');
      else if (code >= 0x6F0 && code <= 0x6F9) other = '0' + (code - 0x6F0);
      else continue;
      key.mCodes = new int[] {other};
      key.label = String.valueOf((char) other);
      final String popup = key.popupCharacters == null ? "" : key.popupCharacters.toString();
      final boolean digitFirst = !popup.isEmpty() && Character.isDigit(popup.charAt(0));
      key.popupCharacters = (char) code + (digitFirst ? popup.substring(1) : popup);
      // a key that had no long press gets the engine's one-row popup (AnyKeyboard does this at load)
      if (key.popupResId == 0) key.popupResId = com.menny.android.anysoftkeyboard.R.xml.popup_one_row;
    }
  }

  private String mirzaLettersName() {
    final AnyKeyboard letters =
        mLastSelectedKeyboardIndex < mAlphabetKeyboards.length
            ? mAlphabetKeyboards[mLastSelectedKeyboardIndex]
            : null;
    return letters == null ? "English" : letters.getKeyboardName().toString();
  }

  private boolean mirzaLettersArePersian() {
    if (mLastSelectedKeyboardIndex >= mAlphabetKeyboards.length) return false;
    final AnyKeyboard letters = mAlphabetKeyboards[mLastSelectedKeyboardIndex];
    final String locale = letters == null ? null : letters.getDefaultDictionaryLocale();
    return locale != null && locale.startsWith("fa");
  }

  protected GenericKeyboard createGenericKeyboard(
      AddOn addOn,
      Context context,
      int layoutResId,
      int landscapeLayoutResId,
      String name,
      String keyboardId,
      int mode) {
    return new GenericKeyboard(
        addOn, context, layoutResId, landscapeLayoutResId, name, keyboardId, mode);
  }

  private AnyKeyboard[] getAlphabetKeyboards() {
    ensureKeyboardsAreBuilt();
    return mAlphabetKeyboards;
  }

  @NonNull
  public List<KeyboardAddOnAndBuilder> getEnabledKeyboardsBuilders() {
    ensureKeyboardsAreBuilt();
    return Arrays.asList(mAlphabetKeyboardsCreators);
  }

  public void flushKeyboardsCache() {
    mAlphabetKeyboards = EMPTY_AnyKeyboards;
    mSymbolsKeyboardsArray = EMPTY_AnyKeyboards;
    mAlphabetKeyboardsCreators = EMPTY_Creators;
    mInternetInputLayoutIndex = -1;
    mLastEditorInfo = null;
  }

  private void ensureKeyboardsAreBuilt() {
    if (mAlphabetKeyboards.length == 0
        || mSymbolsKeyboardsArray.length == 0
        || mAlphabetKeyboardsCreators.length == 0) {
      if (mAlphabetKeyboards.length == 0 || mAlphabetKeyboardsCreators.length == 0) {
        final List<KeyboardAddOnAndBuilder> enabledKeyboardBuilders =
            AnyApplication.getKeyboardFactory(mContext).getEnabledAddOns();
        mAlphabetKeyboardsCreators =
            enabledKeyboardBuilders.toArray(new KeyboardAddOnAndBuilder[0]);
        mInternetInputLayoutIndex = findIndexOfInternetInputLayout();
        mAlphabetKeyboards = new AnyKeyboard[mAlphabetKeyboardsCreators.length];
        mLastSelectedKeyboardIndex = 0;
        mKeyboardSwitchedListener.onAvailableKeyboardsChanged(enabledKeyboardBuilders);
      }
      if (mSymbolsKeyboardsArray.length == 0) {
        mSymbolsKeyboardsArray = new AnyKeyboard[SYMBOLS_KEYBOARDS_COUNT];
        if (mLastSelectedSymbolsKeyboard >= mSymbolsKeyboardsArray.length) {
          mLastSelectedSymbolsKeyboard = 0;
        }
      }
    }
  }

  private int findIndexOfInternetInputLayout() {
    for (int index = 0; index < mAlphabetKeyboardsCreators.length; index++) {
      final KeyboardAddOnAndBuilder builder = mAlphabetKeyboardsCreators[index];
      if (TextUtils.equals(builder.getId(), mInternetInputLayoutId)) {
        return index;
      }
    }

    return -1;
  }

  public void setKeyboardMode(
      @InputModeId final int inputModeId, final EditorInfo attr, final boolean restarting) {
    ensureKeyboardsAreBuilt();
    final boolean keyboardGlobalModeChanged =
        attr.inputType != (mLastEditorInfo == null ? 0 : mLastEditorInfo.inputType);
    mLastEditorInfo = attr;
    mKeyboardRowMode = getKeyboardMode(attr);
    boolean resubmitToView = true;
    AnyKeyboard keyboard;

    switch (inputModeId) {
      case INPUT_MODE_DATETIME:
        mAlphabetMode = false;
        mKeyboardLocked = true;
        keyboard = getSymbolsKeyboard(SYMBOLS_KEYBOARD_DATETIME_INDEX);
        // a cached pad does not set it (owner, 5 Dec)
        mLastSelectedSymbolsKeyboard = SYMBOLS_KEYBOARD_DATETIME_INDEX;
        break;
      case INPUT_MODE_NUMBERS:
        mAlphabetMode = false;
        mKeyboardLocked = true;
        keyboard = getSymbolsKeyboard(SYMBOLS_KEYBOARD_NUMBERS_INDEX);
        // a cached pad does not set it (owner, 5 Dec)
        mLastSelectedSymbolsKeyboard = SYMBOLS_KEYBOARD_NUMBERS_INDEX;
        break;
      case INPUT_MODE_SYMBOLS:
        mAlphabetMode = false;
        mKeyboardLocked = true;
        keyboard = getSymbolsKeyboard(SYMBOLS_KEYBOARD_REGULAR_INDEX);
        // a cached pad does not set it (owner, 5 Dec)
        mLastSelectedSymbolsKeyboard = SYMBOLS_KEYBOARD_REGULAR_INDEX;
        break;
      case INPUT_MODE_PHONE:
        mAlphabetMode = false;
        mKeyboardLocked = true;
        // Apps restart input after each change: the same field keeps the signs page (review, 5 Dec).
        final int phonePage =
            restarting
                    && !keyboardGlobalModeChanged
                    && mLastSelectedSymbolsKeyboard == SYMBOLS_KEYBOARD_PHONE_SYMBOLS_INDEX
                ? SYMBOLS_KEYBOARD_PHONE_SYMBOLS_INDEX
                : SYMBOLS_KEYBOARD_PHONE_INDEX;
        keyboard = getSymbolsKeyboard(phonePage);
        // a cached pad does not set it, and the page flip reads it (owner, 5 Dec)
        mLastSelectedSymbolsKeyboard = phonePage;
        break;
      case INPUT_MODE_EMAIL:
      case INPUT_MODE_IM:
      case INPUT_MODE_TEXT:
      case INPUT_MODE_URL:
      default:
        mKeyboardLocked = false;
        // Radical IMEs (Boshiamy / Cangjie / Zhuyin / …) need to stay active even in
        // URL / email fields, users routinely type Chinese into address bars and
        // page search boxes (Edge & Chrome flag both as TYPE_TEXT_VARIATION_URI /
        // TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS). Without this guard we'd silently
        // swap their CJK keyboard for the Internet (English) layout, which is the
        // exact symptom reported by multi-IME pack users.
        //
        // Scoped deliberately to the CURRENTLY-SELECTED keyboard, so users who merely
        // have a radical keyboard enabled (but are typing on, say, English) keep the
        // stock Internet-layout behavior. One globe tap restores the radical keyboard
        // if the field opened before the user switched to it.
        final boolean currentIsRadicalLayout =
            mLastSelectedKeyboardIndex >= 0
                && mLastSelectedKeyboardIndex < mAlphabetKeyboardsCreators.length
                && mAlphabetKeyboardsCreators[mLastSelectedKeyboardIndex] != null
                && mAlphabetKeyboardsCreators[mLastSelectedKeyboardIndex].getHasRadicalInput();
        if ((!restarting && mInternetInputLayoutIndex >= 0)
            && (inputModeId == INPUT_MODE_URL || inputModeId == INPUT_MODE_EMAIL)
            && !currentIsRadicalLayout) {
          // starting with English, but only in non-restarting mode
          // this is a fix for issue #62
          mLastSelectedKeyboardIndex = mInternetInputLayoutIndex;
        } else {
          // trying to re-use last keyboard the user used in this input field.
          if (mPersistLayoutForPackageId
              && !TextUtils.isEmpty(attr.packageName)
              && mAlphabetKeyboardIndexByPackageId.containsKey(attr.packageName)) {
            final CharSequence reusedKeyboardAddOnId =
                mAlphabetKeyboardIndexByPackageId.get(attr.packageName);
            for (int builderIndex = 0;
                builderIndex < mAlphabetKeyboardsCreators.length;
                builderIndex++) {
              KeyboardAddOnAndBuilder builder = mAlphabetKeyboardsCreators[builderIndex];
              if (TextUtils.equals(builder.getId(), reusedKeyboardAddOnId)) {
                Logger.d(
                    TAG, "Reusing keyboard at index %d for app %s", builderIndex, attr.packageName);
                mLastSelectedKeyboardIndex = builderIndex;
              }
            }
          }
        }
        // I'll start with a new alphabet keyboard if
        // 1) this is a non-restarting session, which means it is a brand
        // new input field.
        // 2) this is a restarting, but the mode changed (probably to Normal).
        if (!restarting || keyboardGlobalModeChanged) {
          mAlphabetMode = true;
          keyboard = getAlphabetKeyboard(mLastSelectedKeyboardIndex, attr);
        } else {
          // just keep doing what you did before.
          keyboard = getCurrentKeyboard();
          resubmitToView = false;
        }
        break;
    }

    keyboard.setImeOptions(mContext.getResources(), attr);
    // now show
    if (resubmitToView) {
      mKeyboardSwitchedListener.onAlphabetKeyboardSet(keyboard);
    }
  }

  private boolean isAlphabetMode() {
    return mAlphabetMode;
  }

  public AnyKeyboard nextAlphabetKeyboard(EditorInfo currentEditorInfo, String keyboardId) {
    AnyKeyboard current = getLockedKeyboard(currentEditorInfo);
    if (current != null) return current;

    final List<KeyboardAddOnAndBuilder> enabledKeyboardsBuilders = getEnabledKeyboardsBuilders();
    final int keyboardsCount = enabledKeyboardsBuilders.size();
    for (int keyboardIndex = 0; keyboardIndex < keyboardsCount; keyboardIndex++) {
      if (TextUtils.equals(enabledKeyboardsBuilders.get(keyboardIndex).getId(), keyboardId)) {
        // iterating over builders, so we don't create keyboards just for getting ID
        current = getAlphabetKeyboard(keyboardIndex, currentEditorInfo);
        mAlphabetMode = true;
        mLastSelectedKeyboardIndex = keyboardIndex;
        // returning to the regular symbols keyboard, no matter what
        mLastSelectedSymbolsKeyboard = 0;
        current.setImeOptions(mContext.getResources(), currentEditorInfo);
        mKeyboardSwitchedListener.onAlphabetKeyboardSet(current);
        return current;
      }
    }

    Logger.w(TAG, "For some reason, I can't find keyboard with ID " + keyboardId);
    return null;
  }

  @Nullable
  private AnyKeyboard getLockedKeyboard(EditorInfo currentEditorInfo) {
    if (mKeyboardLocked) {
      AnyKeyboard current = getCurrentKeyboard();
      Logger.i(
          TAG,
          "Request for keyboard but the keyboard-switcher is locked! Returning "
              + current.getKeyboardName());
      current.setImeOptions(mContext.getResources(), currentEditorInfo);
      // locked keyboard is always symbols
      mKeyboardSwitchedListener.onSymbolsKeyboardSet(current);
      return current;
    } else {
      return null;
    }
  }

  public String peekNextSymbolsKeyboard() {
    if (mKeyboardLocked) {
      return mContext.getString(R.string.keyboard_change_locked);
    } else {
      ensureKeyboardsAreBuilt();
      int nextKeyboardIndex = getNextSymbolsKeyboardIndex();
      int tooltipResId;
      switch (nextKeyboardIndex) {
        case SYMBOLS_KEYBOARD_ALT_INDEX:
          tooltipResId = R.string.symbols_alt_keyboard;
          break;
        case SYMBOLS_KEYBOARD_ALT_NUMBERS_INDEX:
          tooltipResId = R.string.symbols_alt_num_keyboard;
          break;
        case SYMBOLS_KEYBOARD_PHONE_INDEX:
          tooltipResId = R.string.symbols_phone_keyboard;
          break;
        case SYMBOLS_KEYBOARD_NUMBERS_INDEX:
          tooltipResId = R.string.symbols_numbers_keyboard;
          break;
        case SYMBOLS_KEYBOARD_DATETIME_INDEX:
          tooltipResId = R.string.symbols_time_keyboard;
          break;
        default:
          // case SYMBOLS_KEYBOARD_REGULAR_INDEX:
          tooltipResId = R.string.symbols_keyboard;
          break;
      }
      return mContext.getString(tooltipResId);
    }
  }

  public CharSequence peekNextAlphabetKeyboard() {
    if (mKeyboardLocked) {
      return mContext.getString(R.string.keyboard_change_locked);
    } else {
      ensureKeyboardsAreBuilt();
      final int keyboardsCount = mAlphabetKeyboardsCreators.length;
      int selectedKeyboard = mLastSelectedKeyboardIndex;
      if (isAlphabetMode()) {
        selectedKeyboard++;
      }

      if (selectedKeyboard >= keyboardsCount) {
        selectedKeyboard = 0;
      }

      // The language key steps on from the letters in use, also from a symbols page (see Language in nextKeyboard).
      final int current = Math.min(mLastSelectedKeyboardIndex, keyboardsCount - 1);
      sMirzaCurrentLettersLocale = mAlphabetKeyboardsCreators[current].getKeyboardLocale();
      sMirzaNextLettersLocale = mAlphabetKeyboardsCreators[(current + 1) % keyboardsCount].getKeyboardLocale();
      final String[] locales = new String[keyboardsCount];
      for (int i = 0; i < keyboardsCount; i++) locales[i] = mAlphabetKeyboardsCreators[i].getKeyboardLocale();
      sMirzaLettersLocales = locales;
      return mAlphabetKeyboardsCreators[selectedKeyboard].getName();
    }
  }

  private AnyKeyboard nextAlphabetKeyboard(EditorInfo currentEditorInfo, boolean supportsPhysical) {
    return scrollAlphabetKeyboard(currentEditorInfo, supportsPhysical, 1);
  }

  private AnyKeyboard scrollAlphabetKeyboard(
      EditorInfo currentEditorInfo, boolean supportsPhysical, int scroll) {
    AnyKeyboard current = getLockedKeyboard(currentEditorInfo);

    if (current == null) {
      final int keyboardsCount = getAlphabetKeyboards().length;
      if (isAlphabetMode()) {
        mLastSelectedKeyboardIndex += scroll;
      }

      mAlphabetMode = true;

      if (mLastSelectedKeyboardIndex >= keyboardsCount) {
        mLastSelectedKeyboardIndex = 0;
      } else if (mLastSelectedKeyboardIndex < 0) {
        mLastSelectedKeyboardIndex = keyboardsCount - 1;
      }

      current = getAlphabetKeyboard(mLastSelectedKeyboardIndex, currentEditorInfo);
      // returning to the regular symbols keyboard, no matter what
      mLastSelectedSymbolsKeyboard = 0;

      if (supportsPhysical) {
        int testsLeft = keyboardsCount;
        while (!(current instanceof HardKeyboardTranslator) && (testsLeft > 0)) {
          mLastSelectedKeyboardIndex += scroll;
          if (mLastSelectedKeyboardIndex >= keyboardsCount) {
            mLastSelectedKeyboardIndex = 0;
          } else if (mLastSelectedKeyboardIndex < 0) {
            mLastSelectedKeyboardIndex = keyboardsCount - 1;
          }
          current = getAlphabetKeyboard(mLastSelectedKeyboardIndex, currentEditorInfo);
          testsLeft--;
        }
        // if we scanned all keyboards... we screwed...
        if (testsLeft == 0) {
          Logger.w(
              TAG,
              "Could not locate the next physical keyboard. Will continue with "
                  + current.getKeyboardName());
        }
      }

      current.setImeOptions(mContext.getResources(), currentEditorInfo);
      mKeyboardSwitchedListener.onAlphabetKeyboardSet(current);
      return current;
    } else {
      return current;
    }
  }

  /** Mirza (spec پ۱۶): the code page takes the engine's third symbols place; its own key opens it. */
  private static final int MIRZA_CODE_INDEX = SYMBOLS_KEYBOARD_ALT_NUMBERS_INDEX;

  public static final String MIRZA_CODE_PAGE_ID = "mirza_symbols_code";

  /** Mirza (spec پ۱۶): shows the code page. The page key on it goes back to the first symbols page. */
  public void mirzaShowCodePage(EditorInfo currentEditorInfo) {
    if (getLockedKeyboard(currentEditorInfo) != null) return;
    mLastSelectedSymbolsKeyboard = MIRZA_CODE_INDEX;
    mAlphabetMode = false;
    AnyKeyboard current = getSymbolsKeyboard(MIRZA_CODE_INDEX);
    current.setImeOptions(mContext.getResources(), currentEditorInfo);
    mKeyboardSwitchedListener.onSymbolsKeyboardSet(current);
  }

  public static final String MIRZA_NUMBER_PAGE_ID = "mirza_number_page";

  /** Mirza: holding «۱۲۳» (or the key back to the letters) opens the number page; off, the hold is as it was. */
  public static volatile boolean sMirzaNumberPageOnHold = false;

  /** Mirza: shows the number page. A field with a pad of its own keeps it (false). */
  public boolean mirzaShowNumberPage(EditorInfo currentEditorInfo) {
    if (getLockedKeyboard(currentEditorInfo) != null) return false;
    mLastSelectedSymbolsKeyboard = MIRZA_NUMBER_PAGE_INDEX;
    mAlphabetMode = false;
    AnyKeyboard current = getSymbolsKeyboard(MIRZA_NUMBER_PAGE_INDEX);
    current.setImeOptions(mContext.getResources(), currentEditorInfo);
    mKeyboardSwitchedListener.onSymbolsKeyboardSet(current);
    return true;
  }

  private AnyKeyboard nextSymbolsKeyboard(EditorInfo currentEditorInfo) {
    return scrollSymbolsKeyboard(currentEditorInfo, 1);
  }

  @NonNull
  private AnyKeyboard scrollSymbolsKeyboard(EditorInfo currentEditorInfo, int scroll) {
    AnyKeyboard locked = getLockedKeyboard(currentEditorInfo);
    if (locked != null) return locked;

    mLastSelectedSymbolsKeyboard = scrollSymbolsKeyboardIndex(scroll);
    mAlphabetMode = false;
    AnyKeyboard current = getSymbolsKeyboard(mLastSelectedSymbolsKeyboard);
    current.setImeOptions(mContext.getResources(), currentEditorInfo);
    mKeyboardSwitchedListener.onSymbolsKeyboardSet(current);
    return current;
  }

  private int getNextSymbolsKeyboardIndex() {
    return scrollSymbolsKeyboardIndex(1);
  }

  private int scrollSymbolsKeyboardIndex(int scroll) {
    // Mirza: the symbols have two pages, «1/2» and «2/2», in every language like Samsung's; the key flips between them.
    if (isAlphabetMode()) return scroll > 0 ? SYMBOLS_KEYBOARD_REGULAR_INDEX : SYMBOLS_KEYBOARD_ALT_INDEX;
    return mLastSelectedSymbolsKeyboard == SYMBOLS_KEYBOARD_REGULAR_INDEX
        ? SYMBOLS_KEYBOARD_ALT_INDEX
        : SYMBOLS_KEYBOARD_REGULAR_INDEX;
  }

  public String getCurrentKeyboardSentenceSeparators() {
    if (isAlphabetMode()) {
      ensureKeyboardsAreBuilt();
      if (mLastSelectedKeyboardIndex < mAlphabetKeyboardsCreators.length) {
        return mAlphabetKeyboardsCreators[mLastSelectedKeyboardIndex].getSentenceSeparators();
      } else {
        return null;
      }
    } else {
      return null;
    }
  }

  private AnyKeyboard getCurrentKeyboard() {
    if (isAlphabetMode()) {
      return getAlphabetKeyboard(mLastSelectedKeyboardIndex, mLastEditorInfo);
    } else {
      return getSymbolsKeyboard(mLastSelectedSymbolsKeyboard);
    }
  }

  @NonNull
  private AnyKeyboard getAlphabetKeyboard(int index, @Nullable EditorInfo editorInfo) {
    AnyKeyboard[] keyboards = getAlphabetKeyboards();
    if (index >= keyboards.length) {
      index = 0;
    }

    AnyKeyboard keyboard = keyboards[index];

    final int mode = getKeyboardMode(editorInfo);
    if (keyboard == null || keyboard.getKeyboardMode() != mode) {
      KeyboardAddOnAndBuilder creator = mAlphabetKeyboardsCreators[index];
      if ((keyboard = keyboards[index] = createKeyboardFromCreator(mode, creator)) == null) {
        // this is bad... Maybe the keyboard plugin was uninstalled and we did not detect.
        flushKeyboardsCache();
        index = 0; // we always have the built-in English keyboard
        return getAlphabetKeyboard(index, editorInfo);
      } else {
        keyboard.loadKeyboard(
            (mInputView != null) ? mInputView.getThemedKeyboardDimens() : mKeyboardDimens);
      }
    }
    if (editorInfo != null && !TextUtils.isEmpty(editorInfo.packageName)) {
      mAlphabetKeyboardIndexByPackageId.put(
          editorInfo.packageName, keyboard.getKeyboardAddOn().getId());
    }
    return keyboard;
  }

  protected AnyKeyboard createKeyboardFromCreator(int mode, KeyboardAddOnAndBuilder creator) {
    return creator.createKeyboard(mode);
  }

  @NonNull
  public AnyKeyboard nextKeyboard(EditorInfo currentEditorInfo, NextKeyboardType type) {
    if (type == NextKeyboardType.AnyInsideMode && mirzaFlipPhonePage(currentEditorInfo)) {
      return getCurrentKeyboard();
    }
    AnyKeyboard locked = getLockedKeyboard(currentEditorInfo);
    if (locked != null) return locked;

    final int alphabetKeyboardsCount = getAlphabetKeyboards().length;
    switch (type) {
      case Alphabet:
      case AlphabetSupportsPhysical:
        return nextAlphabetKeyboard(
            currentEditorInfo, (type == NextKeyboardType.AlphabetSupportsPhysical));
      case Language:
        // Mirza: from a symbols page the alphabet index still names the letters being left, so step on from it.
        // (The engine's Alphabet case keeps the same language there, which the «اب» key relies on.)
        mAlphabetMode = true;
        return nextAlphabetKeyboard(currentEditorInfo, false);
      case Symbols:
        return nextSymbolsKeyboard(currentEditorInfo);
      case Any:
        if (mAlphabetMode) {
          if (mLastSelectedKeyboardIndex >= (alphabetKeyboardsCount - 1)) {
            // we are at the last alphabet keyboard
            mLastSelectedKeyboardIndex = 0;
            return nextSymbolsKeyboard(currentEditorInfo);
          } else {
            return nextAlphabetKeyboard(currentEditorInfo, false);
          }
        } else {
          if (mLastSelectedSymbolsKeyboard >= SYMBOLS_KEYBOARD_LAST_CYCLE_INDEX) {
            // we are at the last symbols keyboard
            mLastSelectedSymbolsKeyboard = SYMBOLS_KEYBOARD_REGULAR_INDEX;
            return nextAlphabetKeyboard(currentEditorInfo, false);
          } else {
            return nextSymbolsKeyboard(currentEditorInfo);
          }
        }
      case PreviousAny:
        if (mAlphabetMode) {
          if (mLastSelectedKeyboardIndex <= 0) {
            // we are at the first alphabet keyboard
            // return to the regular alphabet keyboard, no matter what
            mLastSelectedKeyboardIndex = 0;
            return scrollSymbolsKeyboard(currentEditorInfo, -1);
          } else {
            return scrollAlphabetKeyboard(currentEditorInfo, false, -1);
          }
        } else {
          if (mLastSelectedSymbolsKeyboard <= SYMBOLS_KEYBOARD_REGULAR_INDEX) {
            // we are at the first symbols keyboard
            // return to the regular symbols keyboard, no matter what
            mLastSelectedSymbolsKeyboard = SYMBOLS_KEYBOARD_REGULAR_INDEX;
            // ensure we select the correct alphabet keyboard
            mLastSelectedKeyboardIndex = alphabetKeyboardsCount - 1;
            return scrollAlphabetKeyboard(currentEditorInfo, false, 1);
          } else {
            return scrollSymbolsKeyboard(currentEditorInfo, -1);
          }
        }
      case AnyInsideMode:
        if (mAlphabetMode) {
          // re-calling this function,but with Alphabet
          return nextKeyboard(currentEditorInfo, NextKeyboardType.Alphabet);
        } else {
          // re-calling this function,but with Symbols
          return nextKeyboard(currentEditorInfo, NextKeyboardType.Symbols);
        }
      case OtherMode:
        if (mAlphabetMode) {
          // re-calling this function,but with Symbols
          return nextKeyboard(currentEditorInfo, NextKeyboardType.Symbols);
        } else {
          // re-calling this function,but with Alphabet
          return nextKeyboard(currentEditorInfo, NextKeyboardType.Alphabet);
        }
      default:
        return nextAlphabetKeyboard(currentEditorInfo, false);
    }
  }

  public AnyKeyboard nextAlterKeyboard(EditorInfo currentEditorInfo) {
    AnyKeyboard locked = getLockedKeyboard(currentEditorInfo);
    if (locked != null) return locked;

    AnyKeyboard currentKeyboard = getCurrentKeyboard();

    if (!isAlphabetMode()) {
      if (mLastSelectedSymbolsKeyboard == SYMBOLS_KEYBOARD_REGULAR_INDEX) {
        mLastSelectedSymbolsKeyboard = SYMBOLS_KEYBOARD_ALT_INDEX;
      } else // if (mLastSelectedSymbolsKeyboard ==
      // SYMBOLS_KEYBOARD_ALT_INDEX)
      {
        mLastSelectedSymbolsKeyboard = SYMBOLS_KEYBOARD_REGULAR_INDEX;
      }
      // else return currentKeyboard;

      currentKeyboard = getSymbolsKeyboard(mLastSelectedSymbolsKeyboard);
      currentKeyboard.setImeOptions(mContext.getResources(), currentEditorInfo);

      mKeyboardSwitchedListener.onSymbolsKeyboardSet(currentKeyboard);
      return currentKeyboard;
    }

    return currentKeyboard;
  }

  public boolean isCurrentKeyboardPhysical() {
    AnyKeyboard current = getCurrentKeyboard();
    return (current instanceof HardKeyboardTranslator);
  }

  public void onLowMemory() {
    for (int index = 0; index < mSymbolsKeyboardsArray.length; index++) {
      // in alphabet mode we remove all symbols
      // in non-alphabet, we'll keep the currently used one
      if ((isAlphabetMode() || (mLastSelectedSymbolsKeyboard != index))) {
        mSymbolsKeyboardsArray[index] = null;
      }
    }

    for (int index = 0; index < mAlphabetKeyboards.length; index++) {
      // keeping currently used alphabet
      if (mLastSelectedKeyboardIndex != index) {
        mAlphabetKeyboards[index] = null;
      }
    }
  }

  public boolean shouldPopupForLanguageSwitch() {
    // only in alphabet mode,
    // and only if there are more than two keyboards
    // and only if user requested to have a popup
    return mAlphabetMode && (getAlphabetKeyboards().length > 2) && mShowPopupForLanguageSwitch;
  }

  public void destroy() {
    mDisposable.dispose();
    storeKeyboardByAppMapping();
    flushKeyboardsCache();
    mAlphabetKeyboardIndexByPackageId.clear();
  }

  private void storeKeyboardByAppMapping() {
    Set<String> mapping = new HashSet<>(mAlphabetKeyboardIndexByPackageId.size());
    for (Map.Entry<String, CharSequence> aMapping : mAlphabetKeyboardIndexByPackageId.entrySet()) {
      mapping.add(String.format(Locale.US, "%s -> %s", aMapping.getKey(), aMapping.getValue()));
    }

    AnyApplication.prefs(mContext)
        .getStringSet(R.string.settings_key_persistent_layout_per_package_id_mapping)
        .set(mapping);
  }

  private void loadKeyboardAppMapping() {
    Set<String> mapping =
        AnyApplication.prefs(mContext)
            .getStringSet(R.string.settings_key_persistent_layout_per_package_id_mapping)
            .get();
    for (String aMapping : mapping) {
      String[] mapPair = aMapping.split(PACKAGE_ID_TO_KEYBOARD_ID_TOKEN, -1);
      if (mapPair.length == 2) {
        mAlphabetKeyboardIndexByPackageId.put(mapPair[0], mapPair[1]);
      }
    }
  }

  public enum NextKeyboardType {
    Symbols,
    Alphabet,
    AlphabetSupportsPhysical,
    Any,
    PreviousAny,
    AnyInsideMode,
    OtherMode,
    /** Mirza: the language key, also on a symbols page: the next language, never the same one. */
    Language
  }

  public interface KeyboardSwitchedListener {
    void onAlphabetKeyboardSet(@NonNull AnyKeyboard keyboard);

    void onSymbolsKeyboardSet(@NonNull AnyKeyboard keyboard);

    void onAvailableKeyboardsChanged(@NonNull List<KeyboardAddOnAndBuilder> builders);
  }
}
