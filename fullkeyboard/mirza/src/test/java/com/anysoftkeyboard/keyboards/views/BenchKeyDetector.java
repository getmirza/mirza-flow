package com.anysoftkeyboard.keyboards.views;

import com.anysoftkeyboard.keyboards.AnyKeyboard;
import com.anysoftkeyboard.keyboards.Keyboard;
import java.util.Arrays;

/**
 * Typing bench (plan WP F3): the engine's own touch-to-key step for a tap at (x, y), test-only. {@link
 * ProximityKeyDetector} is package-private, so this wrapper sits in its package. Set up like {@link
 * AnyKeyboardView}: proximity correction on, no view padding, threshold as in {@code
 * AnyKeyboardViewBase.computeProximityThreshold} (copied, since that method is private to the view).
 */
public final class BenchKeyDetector {
  private final ProximityKeyDetector mDetector = new ProximityKeyDetector();
  private final Keyboard.Key[] mKeys;

  public BenchKeyDetector(AnyKeyboard keyboard) {
    final Keyboard.Key[] keys = mDetector.setKeyboard(keyboard, keyboard.getShiftKey());
    mKeys = keys;
    mDetector.setCorrection(0, 0);
    mDetector.setProximityCorrectionEnabled(true);
    int dimensionSum = 0;
    for (Keyboard.Key key : keys) dimensionSum += Math.min(key.width, key.height) + key.gap;
    mDetector.setProximityThreshold((int) (dimensionSum * 1.4f / keys.length));
  }

  /** What one tap sends: the code of the key the detector found, and the nearby codes. */
  public static final class Tap {
    public final int code;
    public final int[] nearby;

    Tap(int code, int[] nearby) {
      this.code = code;
      this.nearby = nearby;
    }
  }

  /**
   * What a tap at (x, y) sends, as {@code PointerTracker.detectAndSendKey} builds it: the key the detector returns
   * (not the key the bench meant to hit, so a touch-mapping change moves the numbers), its code in the shift state
   * [shifted], and the nearby codes with that code swapped to the front. Null: the tap hit no key.
   */
  public Tap tap(int x, int y, boolean shifted) {
    final int[] codes = mDetector.newCodeArray();
    final int index = mDetector.getKeyIndexAndNearbyCodes(x, y, codes);
    if (index < 0 || index >= mKeys.length) return null;
    final int code = mKeys[index].getCodeAtIndex(0, shifted);
    if (codes.length >= 2 && codes[0] != code && codes[1] == code) {
      codes[1] = codes[0];
      codes[0] = code;
    }
    return new Tap(code, Arrays.copyOf(codes, codes.length));
  }
}
