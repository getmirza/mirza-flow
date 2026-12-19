package com.anysoftkeyboard.mirza;

import android.graphics.drawable.Drawable;
import com.anysoftkeyboard.keyboards.Keyboard;

/** Mirza key icons drawn from the layout XML take the key text colour, so they match every theme (light, dark). */
public final class MirzaKeyIcon {
  public static final int HALF_SPACE = 0x200C;

  private MirzaKeyIcon() {}

  public static void tint(Keyboard.Key key, Drawable icon, int keyTextColor) {
    final int code = key.getPrimaryCode();
    if (code == HALF_SPACE
        || (code == com.anysoftkeyboard.api.KeyCodes.SHIFT
            && com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase.sMirzaSoftIcons)) {
      icon.setTint(keyTextColor);
    }
  }
}
