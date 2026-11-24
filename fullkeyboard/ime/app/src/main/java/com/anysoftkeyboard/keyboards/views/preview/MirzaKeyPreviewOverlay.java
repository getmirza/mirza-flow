package com.anysoftkeyboard.keyboards.views.preview;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.PopupWindow;
import com.anysoftkeyboard.keyboards.Keyboard;
import com.anysoftkeyboard.base.utils.CompatUtils;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Mirza (owner, 24 Nov: "the full keyboard is a bit slow"; spec س): the letter shown above a pressed key, drawn in
 * one transparent window that is opened once over the keys (and one key height above them) and never moved. A
 * press only redraws it. ASK's previews were a window per key, added (or moved) on every press: on the emulator
 * trace that window work was the biggest cost of a key press (about 100 ms, more than drawing the keys).
 */
public class MirzaKeyPreviewOverlay implements KeyPreviewsController {
  private static final long HIDE_DELAY_MS = 70;

  private final Context mContext;
  private final Handler mHandler = new Handler(Looper.getMainLooper());
  private final Map<Keyboard.Key, Preview> mShown = new LinkedHashMap<>();
  private final int[] mParentInWindow = new int[2];
  private final Rect mPadding = new Rect();
  private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private PopupWindow mWindow;
  private View mCanvasView;
  private PreviewPopupTheme mTheme;
  /** Where the overlay's top-left sits in the keyboard view's coordinates (it starts above the keys). */
  private int mTopInParent;

  private static final class Preview {
    CharSequence label;
    Drawable icon;
    int textBottom;
    final Rect bounds = new Rect();
  }

  public MirzaKeyPreviewOverlay(Context context) {
    mContext = context;
    mPaint.setTextAlign(Paint.Align.CENTER);
  }

  @Override
  public void showPreviewForKey(
      Keyboard.Key key, Drawable icon, View parentView, PreviewPopupTheme theme) {
    show(key, null, icon, parentView, theme);
  }

  @Override
  public void showPreviewForKey(
      Keyboard.Key key, CharSequence label, View parentView, PreviewPopupTheme theme) {
    show(key, label, null, parentView, theme);
  }

  private void show(
      Keyboard.Key key, CharSequence label, Drawable icon, View parent, PreviewPopupTheme theme) {
    if (!key.showPreview || key.getCodesCount() == 0) return;
    final int code = key.getPrimaryCode();
    if (key.getCodesCount() == 1 && code <= 0) return; // function keys, space and enter show nothing
    if (theme.getPreviewKeyTextSize() <= 0) return;
    if (parent.getWidth() == 0 || parent.getWindowToken() == null) return;
    mTheme = theme;
    ensureWindow(parent, key.height);
    mHandler.removeCallbacksAndMessages(key);
    Preview preview = mShown.get(key);
    if (preview == null) {
      preview = new Preview();
      mShown.put(key, preview);
    }
    preview.label = label;
    preview.icon = icon;
    // Like ASK's "extend" bubble (the theme in use): the key itself plus one key height above it; the letter sits
    // in the upper part. Other themes: a bubble just above the key.
    final boolean extend =
        theme.getPreviewAnimationType() == PreviewPopupTheme.ANIMATION_STYLE_EXTEND;
    final int top = key.y - mTopInParent - key.height;
    final int bottom = extend ? key.y - mTopInParent + key.height : key.y - mTopInParent;
    preview.bounds.set(key.x, top, key.x + key.width, bottom);
    preview.textBottom = top + key.height;
    mCanvasView.invalidate();
  }

  /** Opens the overlay once over [parent] plus room for a bubble above its top row; resizes it if the keys did. */
  private void ensureWindow(View parent, int keyHeight) {
    final int above = keyHeight + keyHeight / 4;
    final int width = parent.getWidth();
    final int height = parent.getHeight() + above;
    parent.getLocationInWindow(mParentInWindow);
    mTopInParent = -above;
    if (mWindow == null) {
      mCanvasView = new View(mContext) {
        @Override
        protected void onDraw(Canvas canvas) {
          drawPreviews(canvas);
        }
      };
      mWindow = new PopupWindow(mCanvasView, width, height);
      CompatUtils.setPopupUnattachedToDecor(mWindow);
      mWindow.setClippingEnabled(false);
      mWindow.setTouchable(false);
      mWindow.setFocusable(false);
      mWindow.setBackgroundDrawable(null);
      mWindow.setAnimationStyle(0);
    }
    final int x = mParentInWindow[0];
    final int y = mParentInWindow[1] - above;
    if (!mWindow.isShowing()) {
      try {
        mWindow.setWidth(width);
        mWindow.setHeight(height);
        mWindow.showAtLocation(parent, Gravity.NO_GRAVITY, x, y);
      } catch (RuntimeException e) {
        // the keyboard window is going away; nothing to show on
      }
    } else if (mWindow.getWidth() != width || mWindow.getHeight() != height) {
      mWindow.update(x, y, width, height); // the keys changed size (symbols, height setting): rare
    }
  }

  private void drawPreviews(Canvas canvas) {
    final PreviewPopupTheme theme = mTheme;
    if (theme == null) return;
    final Drawable background = theme.getPreviewKeyBackground();
    mPaint.setColor(theme.getPreviewKeyTextColor());
    mPaint.setTypeface(theme.getKeyStyle());
    for (Preview p : mShown.values()) {
      if (background != null) {
        background.setBounds(p.bounds);
        background.draw(canvas);
        background.getPadding(mPadding);
      }
      if (p.icon != null) {
        final int w = Math.min(p.icon.getIntrinsicWidth(), p.bounds.width());
        final int h = Math.min(p.icon.getIntrinsicHeight(), p.bounds.height());
        final int left = p.bounds.centerX() - w / 2;
        final int top = (p.bounds.top + p.textBottom) / 2 - h / 2;
        p.icon.setBounds(left, top, left + w, top + h);
        p.icon.draw(canvas);
      } else if (p.label != null) {
        mPaint.setTextSize(
            p.label.length() > 1 ? theme.getPreviewLabelTextSize() : theme.getPreviewKeyTextSize());
        final float baseline =
            (p.bounds.top + p.textBottom) / 2f - (mPaint.descent() + mPaint.ascent()) / 2;
        canvas.drawText(p.label, 0, p.label.length(), p.bounds.centerX(), baseline, mPaint);
      }
    }
  }

  @Override
  public void hidePreviewForKey(Keyboard.Key key) {
    mHandler.removeCallbacksAndMessages(key);
    mHandler.postAtTime(
        () -> {
          if (mShown.remove(key) != null && mCanvasView != null) mCanvasView.invalidate();
        },
        key,
        android.os.SystemClock.uptimeMillis() + HIDE_DELAY_MS);
  }

  @Override
  public void cancelAllPreviews() {
    mHandler.removeCallbacksAndMessages(null);
    mShown.clear();
    // Called on shift and keyboard changes too: the window stays (it hides with the keyboard window).
    if (mCanvasView != null) mCanvasView.invalidate();
  }

  @Override
  public void destroy() {
    cancelAllPreviews();
    if (mWindow != null && mWindow.isShowing()) {
      try {
        mWindow.dismiss();
      } catch (IllegalArgumentException e) {
        // the keyboard window is already gone
      }
    }
    mWindow = null;
    mCanvasView = null;
  }
}
