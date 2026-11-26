package com.anysoftkeyboard.ime;

import android.view.inputmethod.EditorInfo;
import com.anysoftkeyboard.base.utils.Logger;

public abstract class AnySoftKeyboardIncognito extends AnySoftKeyboardWithGestureTyping {

  private boolean mUserEnabledIncognito = false;
  /** Mirza (wave 2a, X3): the current field asks for private mode (no-learning flag or a password). */
  private boolean mFieldRequiresIncognito = false;

  private static final int NUMBER_INCOGNITO_TYPE =
      EditorInfo.TYPE_CLASS_NUMBER | EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD;

  @Override
  public void onStartInputView(EditorInfo info, boolean restarting) {
    super.onStartInputView(info, restarting);

    mFieldRequiresIncognito = fieldAsksForIncognito(info);
    setIncognito(mUserEnabledIncognito, false);
  }

  /**
   * Mirza (wave 2a, X3): the field asks for private mode: it set IME_FLAG_NO_PERSONALIZED_LEARNING, or it is a
   * password field.
   */
  public static boolean fieldRequiresIncognito(EditorInfo info) {
    return info != null && (isNoPersonalizedLearning(info) || isTextPassword(info) || isNumberPassword(info));
  }

  /**
   * Mirza (C2, spec ا۱): the hook for this field's requirement; Mirza adds its own field kinds (a one-time code).
   */
  protected boolean fieldAsksForIncognito(EditorInfo info) {
    return fieldRequiresIncognito(info);
  }

  /**
   * Mirza (wave 2a, X3): the one rule for private mode. It is on when the person switched it on OR the field asks
   * for it; the person's switch can never turn off what the field asks for.
   */
  public static boolean effectiveIncognito(boolean userSwitch, boolean fieldRequires) {
    return userSwitch || fieldRequires;
  }

  protected static boolean isNumberPassword(EditorInfo info) {
    return (info.inputType & NUMBER_INCOGNITO_TYPE) == NUMBER_INCOGNITO_TYPE;
  }

  protected static boolean isNoPersonalizedLearning(EditorInfo info) {
    return (info.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0;
  }

  /**
   * Sets the incognito-mode for the keyboard. Sets all incognito-related attributes. Respects user
   * choice saved in mUserEnabledIncognito
   *
   * @param enable The boolean value the incognito mode should be set to
   * @param byUser True when set by the user, false when automatically invoked.
   */
  protected void setIncognito(boolean enable, boolean byUser) {
    getSuggest().setIncognitoMode(effectiveIncognito(enable, mFieldRequiresIncognito));
    getQuickKeyHistoryRecords().setIncognitoMode(getSuggest().isIncognitoMode());
    setupInputViewWatermark();
    if (byUser) {
      mUserEnabledIncognito = enable;
    }
  }
}
