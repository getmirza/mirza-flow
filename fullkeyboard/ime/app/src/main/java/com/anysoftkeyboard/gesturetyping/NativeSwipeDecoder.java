package com.anysoftkeyboard.gesturetyping;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.anysoftkeyboard.base.utils.Logger;
import com.anysoftkeyboard.dictionaries.Dictionary;
import com.anysoftkeyboard.keyboards.Keyboard;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Mirza: the Rust swipe decoder (fullkeyboard/swipe-core, libmirza_swipe_core.so), the same algorithm as {@link
 * GestureTypingDetector} (parity-tested, scripts/swipe_parity.sh) but faster. {@link #build} runs on a background
 * thread and returns a ready handle; after that the handle is used only on the main thread.
 */
final class NativeSwipeDecoder {
  private static final String TAG = "NativeSwipeDecoder";
  private static final boolean LOADED = load();

  private long mHandle;

  private static boolean load() {
    try {
      System.loadLibrary("mirza_swipe_core");
      return true;
    } catch (Throwable e) {
      // JVM tests: the library built for this machine (mirza/build.gradle sets the path).
      final String path = System.getProperty("mirza.swipe.lib");
      if (path != null && new java.io.File(path).isFile()) {
        try {
          System.load(path);
          return true;
        } catch (Throwable ignored) {
          // fall through
        }
      }
      Logger.w(TAG, "Rust swipe decoder not available, the Java decoder answers: %s", e);
      return false;
    }
  }

  static boolean isAvailable() {
    return LOADED;
  }

  private NativeSwipeDecoder(long handle) {
    mHandle = handle;
  }

  /** Builds the decoder and its word paths. Returns null when the library is missing or the build fails. */
  @Nullable
  static NativeSwipeDecoder build(
      double frequencyFactor,
      int maxSuggestions,
      int minPointDistance,
      int startKeyProximityThreshold,
      @NonNull List<Keyboard.Key> keys,
      @NonNull android.util.SparseArray<Keyboard.Key> keysByCharacter,
      @NonNull List<char[][]> words,
      @NonNull List<int[]> frequencies) {
    if (!LOADED) return null;
    try {
      final IdentityHashMap<Keyboard.Key, Integer> index = new IdentityHashMap<>();
      final int[] rects = new int[keys.size() * 8];
      for (int i = 0; i < keys.size(); i++) {
        final Keyboard.Key k = keys.get(i);
        index.put(k, i);
        rects[i * 8] = k.x;
        rects[i * 8 + 1] = k.y;
        rects[i * 8 + 2] = k.width;
        rects[i * 8 + 3] = k.height;
        rects[i * 8 + 4] = (k.edgeFlags & Keyboard.EDGE_LEFT) != 0 ? 1 : 0;
        rects[i * 8 + 5] = (k.edgeFlags & Keyboard.EDGE_RIGHT) != 0 ? 1 : 0;
        rects[i * 8 + 6] = (k.edgeFlags & Keyboard.EDGE_TOP) != 0 ? 1 : 0;
        rects[i * 8 + 7] = (k.edgeFlags & Keyboard.EDGE_BOTTOM) != 0 ? 1 : 0;
      }
      final int[] mapChars = new int[keysByCharacter.size()];
      final int[] mapKeys = new int[keysByCharacter.size()];
      for (int i = 0; i < keysByCharacter.size(); i++) {
        mapChars[i] = keysByCharacter.keyAt(i);
        final Integer k = index.get(keysByCharacter.valueAt(i));
        mapKeys[i] = k == null ? 0 : k;
      }
      int count = 0;
      int length = 0;
      for (char[][] dict : words) {
        count += dict.length;
        for (char[] w : dict) length += w.length;
      }
      final char[] all = new char[length];
      final int[] ends = new int[count];
      final int[] freqs = new int[count];
      final Set<Character> seen = new LinkedHashSet<>();
      int at = 0;
      int n = 0;
      for (int d = 0; d < words.size(); d++) {
        final char[][] dict = words.get(d);
        final int[] f = frequencies.get(d);
        for (int w = 0; w < dict.length; w++) {
          System.arraycopy(dict[w], 0, all, at, dict[w].length);
          at += dict[w].length;
          ends[n] = at;
          freqs[n] = w < f.length ? f[w] : 0;
          n++;
          for (char c : dict[w]) seen.add(c);
        }
      }
      final ArrayList<Integer> from = new ArrayList<>();
      final ArrayList<Integer> to = new ArrayList<>();
      // Dictionary.toLowerCase for every letter of the words and its lower case (the Rust side looks up both).
      final Set<Character> letters = new LinkedHashSet<>(seen);
      for (char c : seen) letters.add(Character.toLowerCase(c));
      for (char c : letters) {
        from.add((int) c);
        to.add((int) Dictionary.toLowerCase(c));
      }
      final long handle =
          nativeCreate(
              frequencyFactor,
              maxSuggestions,
              minPointDistance,
              startKeyProximityThreshold,
              rects,
              mapChars,
              mapKeys,
              toArray(from),
              toArray(to));
      if (handle == 0) return null;
      nativeSetWords(handle, all, ends, freqs);
      return new NativeSwipeDecoder(handle);
    } catch (Throwable e) {
      Logger.e(TAG, e, "Rust swipe decoder build failed, the Java decoder answers");
      return null;
    }
  }

  private static int[] toArray(List<Integer> list) {
    final int[] a = new int[list.size()];
    for (int i = 0; i < a.length; i++) a[i] = list.get(i);
    return a;
  }

  void setTuning(
      double coverageFactor,
      double coverageTolerance,
      double shapeFactor,
      double shapeFree,
      int shapePool,
      double skipCornerPenalty,
      double logPrior) {
    if (mHandle == 0) return;
    nativeSetTuning(
        mHandle,
        coverageFactor,
        coverageTolerance,
        shapeFactor,
        shapeFree,
        shapePool,
        skipCornerPenalty,
        logPrior);
  }

  int addPoint(int x, int y) {
    return mHandle == 0 ? 0 : nativeAddPoint(mHandle, x, y);
  }

  void clear() {
    if (mHandle != 0) nativeClear(mHandle);
  }

  /** Fills words and weights (best first, lower weight is better). */
  void candidates(@NonNull List<String> words, @NonNull List<Double> weights) {
    words.clear();
    weights.clear();
    if (mHandle == 0) return;
    final String[] w = nativeCandidates(mHandle);
    final double[] v = nativeWeights(mHandle);
    if (w == null || v == null) return;
    for (int i = 0; i < w.length && i < v.length; i++) {
      words.add(w[i]);
      weights.add(v[i]);
    }
  }

  void destroy() {
    final long h = mHandle;
    mHandle = 0;
    if (h != 0) nativeDestroy(h);
  }

  private static native long nativeCreate(
      double frequencyFactor,
      int maxSuggestions,
      int minPointDistance,
      int startThreshold,
      int[] keys,
      int[] mapChars,
      int[] mapKeys,
      int[] foldFrom,
      int[] foldTo);

  private static native void nativeSetWords(long handle, char[] chars, int[] ends, int[] freqs);

  private static native void nativeSetTuning(
      long handle,
      double coverageFactor,
      double coverageTolerance,
      double shapeFactor,
      double shapeFree,
      int shapePool,
      double skipCornerPenalty,
      double logPrior);

  private static native int nativeAddPoint(long handle, int x, int y);

  private static native void nativeClear(long handle);

  private static native String[] nativeCandidates(long handle);

  private static native double[] nativeWeights(long handle);

  private static native void nativeDestroy(long handle);
}
