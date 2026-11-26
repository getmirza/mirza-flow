package com.anysoftkeyboard.keyboards.views;

import androidx.annotation.Nullable;

/**
 * Mirza (plan WP A6, spec پ۴ج): probability-sized touch areas. {@link ProximityKeyDetector} lets a likely next letter
 * take a touch near its edge from an unlikely neighbour. Only the touch areas move; the keys are drawn as before. The
 * logic and the letter table live in Mirza ({@code app.getmirza.keyboard.full.MirzaTouchBias}); this is the hook.
 */
public final class MirzaTouchAreas {
  private MirzaTouchAreas() {}

  /** The next-letter weights the detector asks on every touch. Both calls are constant time (no disk, no dictionary). */
  public interface Bias {
    /**
     * Called once per touch, before {@link #bias}: reads the letters typed so far. False: the touch areas are the
     * drawn keys (a password, URL or e-mail field, no table loaded).
     */
    boolean prepare();

    /**
     * How far the touch area of the key typing {@code code} grows (up to 1) or shrinks (down to -1), in units of
     * {@link #sMaxShift}; {@link Float#NaN} for a code that is not a letter of the current language (that key never
     * takes or loses a touch).
     */
    float bias(int code);
  }

  /** Set by Mirza's keyboard service; null: the engine's own touch-to-key step. */
  @Nullable public static volatile Bias sBias;

  /**
   * The most a touch area grows or shrinks on any side, as a share of the key's shorter side. A touch that is this far
   * or farther inside a key always selects that key (the centre of every key stays its own).
   */
  public static volatile float sMaxShift = 0.2f;
}
