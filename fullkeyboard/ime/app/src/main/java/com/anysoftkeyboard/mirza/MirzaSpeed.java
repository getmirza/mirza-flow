package com.anysoftkeyboard.mirza;

import android.os.SystemClock;
import android.util.Log;
import androidx.annotation.Nullable;
import java.util.Arrays;

/**
 * Mirza speed meter (owner, 24 Nov: "the full keyboard is a bit slow"; spec section س). Measures on the real path, in
 * release builds, with almost no cost (a few array writes per touch):
 *
 * <ul>
 *   <li>{@link #KEY_REACTION}: touch to the keyboard's next drawn frame (س۱).
 *   <li>{@link #CHAR_WRITTEN}: the touch that types a letter to the letter handed to the app (س۲).
 *   <li>{@link #SUGGESTIONS}: the time to work out the suggestion strip after a letter (س۳).
 *   <li>{@link #OPEN}: the keyboard asked to show to its first drawn frame (س۴).
 *   <li>{@link #SWITCH}: voice ↔ keys tap to the first drawn frame of the other side (س۵).
 * </ul>
 *
 * Every {@link #REPORT_EVERY} letters a summary (median and worst 5%) goes to logcat (tag MirzaSpeed) and to {@link
 * #sink}, which the Mirza app sends as a usage event, so the numbers come from people's own phones.
 */
public final class MirzaSpeed {
  public static final int KEY_REACTION = 0;
  public static final int CHAR_WRITTEN = 1;
  public static final int SUGGESTIONS = 2;
  public static final int OPEN = 3;
  public static final int SWITCH = 4;
  public static final String[] NAMES = {"key_reaction", "char_written", "suggestions", "open", "switch"};

  private static final String TAG = "MirzaSpeed";
  public static final int REPORT_EVERY = 200;
  private static final int SIZE = 256;

  /** Receives a summary: name -> {count, median ms, worst-5% ms}. Set by the Mirza app; null leaves only logcat. */
  public interface Sink {
    void report(String summary, long[][] stats);
  }

  @Nullable public static volatile Sink sink;

  /**
   * True while the keyboard is in private mode: nothing is measured then, so no number from private typing is in a
   * later summary (C2 review 2, finding 7).
   */
  public static volatile boolean sPaused;

  private static final long[][] samples = new long[NAMES.length][SIZE];
  private static final int[] counts = new int[NAMES.length];
  private static long touchAt;
  private static long frameWaitFrom;
  private static int frameWaitKind = -1;
  /** Frame waits that a newer one replaced before any frame closed them (not measured; counted in the summary). */
  private static long replacedWaits;
  private static int lettersSinceReport;
  private static long frames;
  private static long slowFrames;

  /** One drawn frame of the keyboard window and how long it took (ms); over 16 ms is a slow frame (س۶). */
  public static synchronized void frame(double ms) {
    if (sPaused) return;
    frames++;
    if (ms > 16.7) slowFrames++;
  }

  private MirzaSpeed() {}

  public static synchronized void add(int kind, long ms) {
    if (sPaused) return;
    if (ms < 0 || ms > 10_000) return; // a clock jump or a stale mark, not a measurement
    samples[kind][counts[kind] % SIZE] = ms;
    counts[kind]++;
    if ((kind == OPEN || kind == SWITCH) && Log.isLoggable(TAG, Log.DEBUG)) {
      Log.d(TAG, NAMES[kind] + "_sample ms=" + ms);
    }
    if (kind == CHAR_WRITTEN && ++lettersSinceReport >= REPORT_EVERY) {
      lettersSinceReport = 0;
      report();
    }
  }

  /**
   * A finger goes down on the keys (its event time, uptime ms): the next drawn frame closes a key reaction. Only the
   * down starts it; the up of the same touch does not (KS-8).
   */
  public static synchronized void touched(long eventTime) {
    touchAt = eventTime;
    waitForFrame(KEY_REACTION, eventTime);
  }

  /** A finger goes up or a pointer lifts (its event time): only the touch it ends is kept for a letter's measurement. */
  public static synchronized void touchUp(long eventTime) {
    touchAt = eventTime;
  }

  /** A letter was handed to the app: measured from the touch that typed it, which then ends (KS-8). */
  public static void charWritten() {
    final long t;
    synchronized (MirzaSpeed.class) {
      t = touchAt;
      touchAt = 0;
    }
    if (t > 0) add(CHAR_WRITTEN, SystemClock.uptimeMillis() - t);
  }

  /** The next drawn frame of the keyboard closes a measurement of [kind] started at [from] (uptime ms). */
  public static synchronized void waitForFrame(int kind, long from) {
    if (frameWaitKind >= 0) replacedWaits++;
    frameWaitKind = kind;
    frameWaitFrom = from;
  }

  /** How many frame waits were replaced before a frame closed them (KS-8). */
  public static synchronized long replacedWaits() {
    return replacedWaits;
  }

  /** Called at the end of drawing the keys (or the voice panel). */
  public static void frameDrawn() {
    final int kind;
    final long from;
    synchronized (MirzaSpeed.class) {
      kind = frameWaitKind;
      from = frameWaitFrom;
      frameWaitKind = -1;
    }
    if (kind >= 0) add(kind, SystemClock.uptimeMillis() - from);
  }

  /** Median and worst 5% of the kept samples (the last {@code SIZE}). */
  public static long[] stats(long[] values, int count) {
    final int n = Math.min(count, values.length);
    if (n == 0) return new long[] {0, 0, 0};
    final long[] sorted = Arrays.copyOf(values, n);
    Arrays.sort(sorted);
    return new long[] {count, sorted[(n - 1) / 2], sorted[(int) Math.ceil(n * 0.95) - 1]};
  }

  public static synchronized String report() {
    final StringBuilder line = new StringBuilder();
    final long[][] all = new long[NAMES.length][];
    for (int k = 0; k < NAMES.length; k++) {
      all[k] = stats(samples[k], counts[k]);
      line.append(NAMES[k]).append(" n=").append(all[k][0]).append(" p50=").append(all[k][1])
          .append(" p95=").append(all[k][2]).append("; ");
    }
    line.append("slow_frames ").append(slowFrames).append('/').append(frames)
        .append(" replaced_waits ").append(replacedWaits);
    final String summary = line.toString();
    Log.i(TAG, summary);
    final Sink s = sink;
    if (s != null) s.report(summary, all);
    return summary;
  }

  /** Clears everything (tests and a fresh measuring run). */
  public static synchronized void reset() {
    for (int k = 0; k < NAMES.length; k++) counts[k] = 0;
    touchAt = 0;
    frameWaitKind = -1;
    replacedWaits = 0;
    lettersSinceReport = 0;
    frames = 0;
    slowFrames = 0;
  }

  public static synchronized long[] frameCounts() {
    return new long[] {frames, slowFrames};
  }
}
