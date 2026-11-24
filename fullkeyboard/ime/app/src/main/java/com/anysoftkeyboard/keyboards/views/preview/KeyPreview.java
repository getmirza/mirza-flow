package com.anysoftkeyboard.keyboards.views.preview;

import android.graphics.Point;
import android.graphics.drawable.Drawable;
import com.anysoftkeyboard.keyboards.Keyboard;

public interface KeyPreview {
  void showPreviewForKey(Keyboard.Key key, CharSequence label, Point previewPosition);

  void showPreviewForKey(Keyboard.Key key, Drawable icon, Point previewPosition);

  void dismiss();

  /**
   * Mirza (owner, 24 Nov: "a bit slow"; spec س): hides the preview between key presses without removing its window.
   * Adding and removing a window on every key press cost about 100 ms per press on the emulator trace.
   */
  default void hide() {
    dismiss();
  }
}
