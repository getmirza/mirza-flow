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

  public BenchKeyDetector(AnyKeyboard keyboard) {
    final Keyboard.Key[] keys = mDetector.setKeyboard(keyboard, keyboard.getShiftKey());
    mDetector.setCorrection(0, 0);
    mDetector.setProximityCorrectionEnabled(true);
    int dimensionSum = 0;
    for (Keyboard.Key key : keys) dimensionSum += Math.min(key.width, key.height) + key.gap;
    mDetector.setProximityThreshold((int) (dimensionSum * 1.4f / keys.length));
  }

  /** The codes the keyboard sends with a tap at (x, y), as {@code PointerTracker} builds them. */
  public int[] nearbyCodes(int x, int y, int code) {
    final int[] codes = mDetector.newCodeArray();
    mDetector.getKeyIndexAndNearbyCodes(x, y, codes);
    if (codes.length >= 2 && codes[0] != code && codes[1] == code) {
      codes[1] = codes[0];
      codes[0] = code;
    }
    return Arrays.copyOf(codes, codes.length);
  }
}
