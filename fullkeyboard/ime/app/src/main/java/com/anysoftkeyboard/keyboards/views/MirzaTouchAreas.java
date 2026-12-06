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
     * Called once per touch, before {@link #bias}, with no allocation: {@link #ON}, {@link #OFF} (the drawn keys: a
     * field where the feature is off, no table, an unknown context) or {@link #HELD} (another key press is not written
     * yet: only the touch that made the last decision keeps it, every other touch gets the drawn keys).
     */
    int prepare();

    /**
     * How far the touch area of the key typing {@code code} grows (up to 1) or shrinks (down to -1), in units of
     * {@link #sMaxShift}; {@link Float#NaN} for a code that is not a letter of the current language (that key never
     * takes or loses a touch).
     */
    float bias(int code);
  }

  public static final int OFF = 0;
  public static final int ON = 1;
  public static final int HELD = 2;

  /** Set by Mirza's keyboard service; null: the engine's own touch-to-key step. */
  @Nullable public static volatile Bias sBias;

  /**
   * The most a touch area grows or shrinks on any side, as a share of the key's shorter side. A touch that is this far
   * or farther inside a key always selects that key (the centre of every key stays its own).
   */
  public static volatile float sMaxShift = 0.15f;

  /**
   * True (A6 review 1): the touch areas act only on touches outside every drawn key (the gaps between keys),
   * so a touch inside a drawn key always selects that key and a letter is never taken from inside its own key. False:
   * they also act up to {@link #sMaxShift} inside a key's border (measured on the touch-replay bench only,
   * keyboard/TYPING_BENCH.md, A6). Default false since 6 Dec 2026 (owner step 1; bench: 6% fewer wrong letters at
   * noise 0.25, about 1 in 15000 taken from inside its key).
   */
  public static volatile boolean sOutsideKeysOnly = false;

  /**
   * Learned thumb drift in pixels, added to every touch ({@code app.getmirza.keyboard.full.MirzaTouchDrift}); 0 until
   * the user's own corrections have taught it.
   */
  public static volatile int sDriftX = 0;

  public static volatile int sDriftY = 0;

  /**
   * The last touch the detector turned into a key (corrected coordinates) and that key's centre and size, for the
   * drift learner. Written on the touch path (plain fields, no allocation); read when the key is written.
   */
  public static volatile int sLastTouchX, sLastTouchY, sLastKeyX, sLastKeyY, sLastKeyW, sLastKeyH, sLastKeyCode;
}
