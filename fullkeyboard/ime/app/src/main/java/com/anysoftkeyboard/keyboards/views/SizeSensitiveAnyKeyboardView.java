package com.anysoftkeyboard.keyboards.views;

import android.content.Context;
import android.util.AttributeSet;

public class SizeSensitiveAnyKeyboardView extends AnyKeyboardViewBase {
  public SizeSensitiveAnyKeyboardView(Context context, AttributeSet attrs) {
    super(context, attrs);
  }

  public SizeSensitiveAnyKeyboardView(Context context, AttributeSet attrs, int defStyle) {
    super(context, attrs, defStyle);
  }

  @Override
  public void onSizeChanged(int w, int h, int oldw, int oldh) {
    super.onSizeChanged(w, h, oldw, oldh);
    if (getKeyboard() != null) {
      mKeyboardDimens.setKeyboardMaxWidth(w - getPaddingLeft() - getPaddingRight());
      // Mirza (owner, 29 Nov): the keys span the width inside the padding, as the line above sets; the view's whole
      // width made the keyboard shown at the first layout (a number pad in a phone field) run past the right edge.
      final int padding = getPaddingLeft() + getPaddingRight();
      getKeyboard().onKeyboardViewWidthChanged(w - padding, oldw == 0 ? 0 : oldw - padding);
      setKeyboard(getKeyboard(), mNextAlphabetKeyboardName, mNextSymbolsKeyboardName);
    }
  }
}
