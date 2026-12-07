/*
 * Copyright (c) 2013 Menny Even-Danan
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

package com.anysoftkeyboard.keyboards.views;

import com.anysoftkeyboard.api.KeyCodes;
import com.anysoftkeyboard.keyboards.AnyKeyboard;
import com.anysoftkeyboard.keyboards.Keyboard;
import java.util.Arrays;

class ProximityKeyDetector extends KeyDetector {
  private static final int MAX_NEARBY_KEYS = 36;

  // working area
  private int[] mDistances = new int[MAX_NEARBY_KEYS];

  // Mirza (A6): the last touch the touch areas decided, for the same finger's move and up.
  private int mMirzaDrawn = AnyKeyboardViewBase.NOT_A_KEY;
  private int mMirzaChosen = AnyKeyboardViewBase.NOT_A_KEY;
  private int mMirzaX;
  private int mMirzaY;

  ProximityKeyDetector() {
    super();
  }

  @Override
  protected int getMaxNearbyKeys() {
    return MAX_NEARBY_KEYS;
  }

  @Override
  public int getKeyIndexAndNearbyCodes(int x, int y, int[] allKeys) {
    final AnyKeyboard keyboard = mKeyboard;
    if (keyboard == null) return 0;

    final Keyboard.Key[] keys = getKeys();
    final int touchX = getTouchX(x);
    final int touchY = getTouchY(y);
    int primaryIndex = AnyKeyboardViewBase.NOT_A_KEY;
    int closestKey = AnyKeyboardViewBase.NOT_A_KEY;
    int closestKeyDist = mProximityThresholdSquare + 1;
    boolean hasSpace = false;
    int[] distances = mDistances;
    Arrays.fill(distances, Integer.MAX_VALUE);
    int[] nearestKeyIndices = keyboard.getNearestKeysIndices(touchX, touchY);
    for (int nearestKeyIndex : nearestKeyIndices) {
      final Keyboard.Key key = keys[nearestKeyIndex];

      int dist = 0;
      boolean isInside = key.isInside(touchX, touchY);
      if (isInside) {
        primaryIndex = nearestKeyIndex;
      }

      if (((mProximityCorrectOn
                  && (dist = key.squaredDistanceFrom(touchX, touchY)) < mProximityThresholdSquare)
              || isInside)
          && key.getPrimaryCode() >= KeyCodes.SPACE) {
        // Find insertion point
        final int nCodes = key.getCodesCount();
        if (dist < closestKeyDist) {
          closestKeyDist = dist;
          closestKey = nearestKeyIndex;
        }

        if (allKeys == null) continue;
        if (key.getPrimaryCode() == KeyCodes.SPACE) {
          hasSpace = true;
        }

        for (int j = 0; j < distances.length; j++) {
          if (distances[j] > dist) {
            // Make space for nCodes mCodes
            System.arraycopy(distances, j, distances, j + nCodes, distances.length - j - nCodes);
            System.arraycopy(allKeys, j, allKeys, j + nCodes, allKeys.length - j - nCodes);
            for (int codeIndex = 0; codeIndex < nCodes; codeIndex++)
              allKeys[j + codeIndex] = key.getCodeAtIndex(codeIndex, keyboard.isShifted());
            Arrays.fill(distances, j, j + nCodes, dist);
            break;
          }
        }
      }
    }
    if (primaryIndex == AnyKeyboardViewBase.NOT_A_KEY) {
      primaryIndex = closestKey;
    }
    if (!mirzaInsideAnyKey(keys, touchX, touchY)) {
      final int edgeKey = mirzaBottomRowKey(keys, touchX, touchY);
      if (edgeKey != AnyKeyboardViewBase.NOT_A_KEY) {
        primaryIndex = edgeKey;
        if (allKeys != null && keys[edgeKey].getCodesCount() > 0 && keys[edgeKey].getPrimaryCode() >= KeyCodes.SPACE) {
          allKeys[0] = keys[edgeKey].getCodeAtIndex(0, keyboard.isShifted());
        }
      }
    }
    final MirzaTouchAreas.Bias bias = MirzaTouchAreas.sBias;
    final int state =
        bias == null || primaryIndex == AnyKeyboardViewBase.NOT_A_KEY
            ? MirzaTouchAreas.OFF
            : bias.prepare();
    int likely = primaryIndex;
    if (state == MirzaTouchAreas.ON) {
      likely = mirzaLikelyKey(keys, primaryIndex, nearestKeyIndices, touchX, touchY, bias);
      mMirzaDrawn = primaryIndex;
      mMirzaChosen = likely;
      mMirzaX = touchX;
      mMirzaY = touchY;
    } else if (state == MirzaTouchAreas.HELD
        && primaryIndex == mMirzaDrawn
        && mMirzaChosen < keys.length
        && Math.abs(touchX - mMirzaX) + Math.abs(touchY - mMirzaY)
            <= MirzaTouchAreas.sMaxShift * Math.min(keys[primaryIndex].width, keys[primaryIndex].height)) {
      // The same finger, still where it went down (its move or up while its own press is pending): same key.
      likely = mMirzaChosen;
    } else if (state == MirzaTouchAreas.OFF) {
      mMirzaDrawn = AnyKeyboardViewBase.NOT_A_KEY;
    }
    if (primaryIndex != AnyKeyboardViewBase.NOT_A_KEY) {
      final Keyboard.Key k = keys[primaryIndex];
      MirzaTouchAreas.sLastTouchX = touchX;
      MirzaTouchAreas.sLastTouchY = touchY;
      MirzaTouchAreas.sLastKeyX = k.x + k.width / 2;
      MirzaTouchAreas.sLastKeyY = k.y + k.height / 2;
      MirzaTouchAreas.sLastKeyW = k.width;
      MirzaTouchAreas.sLastKeyH = k.height;
      MirzaTouchAreas.sLastKeyCode = k.getPrimaryCode();
    }
    if (likely != primaryIndex) {
      primaryIndex = likely;
      if (allKeys != null) {
        mirzaMoveToFront(allKeys, keys[likely].getCodeAtIndex(0, keyboard.isShifted()));
      }
    }

    if (hasSpace) {
      allKeys[allKeys.length - 1] = KeyCodes.SPACE;
    }
    return primaryIndex;
  }

  /**
   * Mirza (WP A6, spec پ۴ج): the letter key a touch selects when likely letters have larger touch areas. Each letter
   * key's area grows or shrinks by {@code bias * shift} on every side ({@link MirzaTouchAreas}); the touch goes to the
   * key with the smallest signed distance minus that growth (negative inside a key). Between two neighbours the border
   * moves by at most {@code shift}, so a touch {@code shift} or more inside a key always selects it. Only letter keys
   * take part, each with the letter it types now (the shifted letter on a shifted page, as {@code PointerTracker}
   * sends it). Constant time: the few keys near the touch.
   */
  private int mirzaLikelyKey(
      Keyboard.Key[] keys, int primary, int[] near, int x, int y, MirzaTouchAreas.Bias bias) {
    final Keyboard.Key a = keys[primary];
    final float biasA = bias.bias(a.getCodeAtIndex(0, isKeyShifted(a)));
    if (Float.isNaN(biasA)) return primary;
    final float shift = MirzaTouchAreas.sMaxShift * Math.min(a.width, a.height);
    final float depthA = mirzaDepth(a, x, y);
    if (depthA >= shift) return primary; // the centre of a key is always its own
    if (MirzaTouchAreas.sOutsideKeysOnly && a.isInside(x, y)) return primary;
    // A neighbour b takes the touch when its distance d < shift * (biasB - biasA) - depthA, and biasB <= 1.
    final float reach = shift * (1f - biasA) - depthA;
    if (reach <= 0f) return primary;
    final float reachSquare = reach * reach;
    float best = -depthA - shift * biasA;
    int bestIndex = primary;
    for (int index : near) {
      if (index == primary) continue;
      final Keyboard.Key b = keys[index];
      final int square = b.squaredDistanceFrom(x, y);
      if (square >= reachSquare) continue;
      final float biasB = bias.bias(b.getCodeAtIndex(0, isKeyShifted(b)));
      if (Float.isNaN(biasB)) continue;
      final float score = (float) Math.sqrt(square) - shift * biasB;
      if (score < best) {
        best = score;
        bestIndex = index;
      }
    }
    return bestIndex;
  }

  /** On a drawn key itself (the edge keys' reach past the keyboard does not count). */
  private static boolean mirzaInsideAnyKey(Keyboard.Key[] keys, int x, int y) {
    for (Keyboard.Key key : keys) {
      if (x >= key.x && x < key.x + key.width && y >= key.y && y < key.y + key.height) return true;
    }
    return false;
  }

  /**
   * Mirza (owner, 7 Dec 2026): the bottom row's touch areas reach the bottom edge of the view (the strip below the last
   * row and the padding under it) and the left and right screen edges; the drawn keys do not change. For a touch
   * outside every drawn key and at or below the top of the bottom row: the bottom-row key nearest in x. Returns
   * NOT_A_KEY for any other touch.
   */
  private static int mirzaBottomRowKey(Keyboard.Key[] keys, int x, int y) {
    int bottom = Integer.MIN_VALUE;
    for (Keyboard.Key key : keys) {
      bottom = Math.max(bottom, key.y + key.height);
    }
    int rowTop = Integer.MAX_VALUE;
    for (Keyboard.Key key : keys) {
      if (key.y + key.height != bottom) continue;
      rowTop = Math.min(rowTop, key.y);
    }
    if (y < rowTop) return AnyKeyboardViewBase.NOT_A_KEY;
    int best = AnyKeyboardViewBase.NOT_A_KEY;
    int bestDistance = Integer.MAX_VALUE;
    for (int i = 0; i < keys.length; i++) {
      final Keyboard.Key key = keys[i];
      if (key.y + key.height != bottom) continue;
      final int distance = x < key.x ? key.x - x : Math.max(0, x - (key.x + key.width - 1));
      if (distance < bestDistance) {
        bestDistance = distance;
        best = i;
      }
    }
    return best;
  }

  /** How far (x, y) is inside the key from its nearest side, negative outside; keyboard edges do not count. */
  private static float mirzaDepth(Keyboard.Key key, int x, int y) {
    if (!key.isInside(x, y)) return -(float) Math.sqrt(key.squaredDistanceFrom(x, y));
    final int flags = key.edgeFlags;
    int depth = Integer.MAX_VALUE;
    if ((flags & Keyboard.EDGE_LEFT) == 0) depth = Math.min(depth, x - key.x);
    if ((flags & Keyboard.EDGE_RIGHT) == 0) depth = Math.min(depth, key.x + key.width - x);
    if ((flags & Keyboard.EDGE_TOP) == 0) depth = Math.min(depth, y - key.y);
    if ((flags & Keyboard.EDGE_BOTTOM) == 0) depth = Math.min(depth, key.y + key.height - y);
    return Math.max(0, depth);
  }

  /** Puts [code] first in the nearby codes, keeping the order of the others. */
  private static void mirzaMoveToFront(int[] codes, int code) {
    for (int i = 0; i < codes.length; i++) {
      if (codes[i] == code) {
        System.arraycopy(codes, 0, codes, 1, i);
        codes[0] = code;
        return;
      }
    }
  }
}
