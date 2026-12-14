/*
 * Copyright (c) 2021 Menny Even-Danan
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

package com.anysoftkeyboard.devicespecific;

import android.os.VibrationEffect;
import android.os.Vibrator;
import androidx.annotation.RequiresApi;

@RequiresApi(29)
public class PressVibratorV29 extends PressVibratorV26 {
  private boolean mSystemVibe;
  private boolean mSystemHapticEnabled;
  private static final int PRESS_PREDEFINED = VibrationEffect.EFFECT_CLICK;
  private static final int LONG_PRESS_PREDEFINED = VibrationEffect.EFFECT_HEAVY_CLICK;

  public PressVibratorV29(Vibrator vibe) {
    super(vibe);
  }

  @Override
  public void setDuration(int duration) {
    this.mDuration = duration;
    if (!mSystemVibe)
      mVibration =
          this.mDuration > 0 ? VibrationEffect.createOneShot(this.mDuration, AMPLITUDE) : null;
  }

  @Override
  public void setLongPressDuration(int duration) {
    mLongPressDuration = duration;
    if (!mSystemVibe)
      mLongPressVibration =
          mLongPressDuration > 0
              ? VibrationEffect.createOneShot(mLongPressDuration, AMPLITUDE)
              : null;
  }

  @Override
  public void setUseSystemVibration(boolean system, boolean systemWideHapticEnabled) {
    mSystemVibe = system;
    mSystemHapticEnabled = systemWideHapticEnabled;
    if (system) {
      mVibration = VibrationEffect.createPredefined(PRESS_PREDEFINED);
      mLongPressVibration = VibrationEffect.createPredefined(LONG_PRESS_PREDEFINED);
    } else {
      setDuration(mDuration);
      setLongPressDuration(mLongPressDuration);
    }
  }

  /**
   * Android 14 and later send View.performHapticFeedback to the system without waiting for it (a one-way call); {@link
   * Vibrator#vibrate} waits for the system's answer, on the main thread, before the key is drawn pressed. The same
   * click (KEYBOARD_TAP is the system's keyboard click), the same settings: only the system's own vibration.
   */
  @Override
  public boolean tapThroughView(@androidx.annotation.Nullable android.view.View view) {
    // A view off the screen, or one that refuses haptics, would stay silent: the old way vibrates then.
    if (!mSystemVibe
        || view == null
        || android.os.Build.VERSION.SDK_INT < 34
        || !view.isAttachedToWindow()
        || !view.isHapticFeedbackEnabled()) return false;
    if (mSystemHapticEnabled && !checkSuppressed()) {
      view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
    }
    return true;
  }

  @Override
  public void vibrate(boolean longPress) {
    if (mSystemVibe && !mSystemHapticEnabled) return;

    super.vibrate(longPress);
  }
}
