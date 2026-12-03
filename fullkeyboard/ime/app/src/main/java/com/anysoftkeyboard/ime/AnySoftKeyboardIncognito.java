package com.anysoftkeyboard.ime;

import android.view.inputmethod.EditorInfo;
import com.anysoftkeyboard.base.utils.Logger;

public abstract class AnySoftKeyboardIncognito extends AnySoftKeyboardWithGestureTyping {

  private boolean mUserEnabledIncognito = false;
  /** Mirza (wave 2a, X3): the current field asks for private mode (no-learning flag or a password). */
  private boolean mFieldRequiresIncognito = false;

  private static final int NUMBER_INCOGNITO_TYPE =
      EditorInfo.TYPE_CLASS_NUMBER | EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD;

  /**
   * Mirza (C2 review 2, finding 2): the field's private mode holds from the start of the input session, before the
   * keys show and also when they never show (a hardware keyboard, a copy made while the keys are hidden).
   */
  @Override
  public void onStartInput(EditorInfo info, boolean restarting) {
    super.onStartInput(info, restarting);

    mFieldRequiresIncognito = fieldRequiresIncognito(info) || fieldAsksPrivate(info);
    setIncognito(mUserEnabledIncognito, false);
  }

  @Override
  public void onStartInputView(EditorInfo info, boolean restarting) {
    super.onStartInputView(info, restarting);

    mFieldRequiresIncognito = fieldRequiresIncognito(info) || fieldAsksPrivate(info);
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
   * Mirza (V5, review 1): a field the subclass knows is private although its flags do not say so (a plain-text
   * one-time-code field). Called after the subclass read the field.
   */
  protected boolean fieldAsksPrivate(EditorInfo info) {
    return false;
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
