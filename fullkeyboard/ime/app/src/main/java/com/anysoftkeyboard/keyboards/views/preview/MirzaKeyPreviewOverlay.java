package com.anysoftkeyboard.keyboards.views.preview;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import com.anysoftkeyboard.keyboards.Keyboard;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Draws the key bubble over the IME content, using the existing window's decor. A separate
 * transparent window adds a second surface and RenderThread synchronization to each preview frame.
 */
public class MirzaKeyPreviewOverlay implements KeyPreviewsController {
  private static final long HIDE_DELAY_MS = 70;

  /** The bubble's shape follows the theme (ASK's "extend" or above the key). */
  public static final int SHAPE_THEME = -1;
  /** Stretched over the key: the key plus one key height above it (the Mirza theme's look until Dec 2026). */
  public static final int SHAPE_EXTEND = 0;
  /** A box above the key with the theme's small corners, as on Samsung's keyboard. */
  public static final int SHAPE_SQUARE = 1;
  /** A round bubble above the key, as on Gboard. */
  public static final int SHAPE_ROUND = 2;

  /** «شکل حرف هنگام لمس» (owner, 21 Dec 2026); set by Mirza's settings, read on each press. */
  public static volatile int sMirzaShape = SHAPE_THEME;

  private final Context mContext;
  private final Handler mHandler = new Handler(Looper.getMainLooper());
  private final Map<Keyboard.Key, Preview> mShown = new LinkedHashMap<>();
  private final int[] mParentInWindow = new int[2];
  private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final int[] mRootInWindow = new int[2];
  private ViewGroup mRoot;
  private View mCanvasView;
  private PreviewPopupTheme mTheme;
  /** The theme's background with fully round corners, made once per theme background for [SHAPE_ROUND]. */
  private Drawable mRoundSource;
  private Drawable mRound;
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
    if (!ensureOverlay(parent, key.height)) return;
    mHandler.removeCallbacksAndMessages(key);
    Preview preview = mShown.get(key);
    if (preview == null) {
      preview = new Preview();
      mShown.put(key, preview);
      com.anysoftkeyboard.mirza.MirzaDiag.preview(true, mShown.size());
    }
    preview.label = label;
    preview.icon = icon;
    // Like ASK's "extend" bubble (the theme in use): the key itself plus one key height above it; the letter sits
    // in the upper part. Other themes: a bubble just above the key.
    final int shape = sMirzaShape;
    final boolean extend =
        shape == SHAPE_THEME
            ? theme.getPreviewAnimationType() == PreviewPopupTheme.ANIMATION_STYLE_EXTEND
            : shape == SHAPE_EXTEND;
    final int top = key.y - mTopInParent - key.height;
    final int bottom = extend ? key.y - mTopInParent + key.height : key.y - mTopInParent;
    preview.bounds.set(key.x, top, key.x + key.width, bottom);
    preview.textBottom = top + key.height;
    mCanvasView.invalidate();
  }

  /** The decor covers the area above the keys too. Its overlay does not take touch or layout space. */
  private boolean ensureOverlay(View parent, int keyHeight) {
    if (!(parent.getRootView() instanceof ViewGroup)) return false;
    final ViewGroup root = (ViewGroup) parent.getRootView();
    if (mRoot != root) {
      if (mRoot != null) mRoot.getOverlay().remove(mCanvasView);
      mRoot = root;
      mCanvasView = new View(mContext) {
        @Override
        protected void onDraw(Canvas canvas) {
          drawPreviews(canvas);
        }
      };
      root.getOverlay().add(mCanvasView);
    }

    parent.getLocationInWindow(mParentInWindow);
    root.getLocationInWindow(mRootInWindow);
    final int above = keyHeight + keyHeight / 4;
    mTopInParent = -above;
    final int left = mParentInWindow[0] - mRootInWindow[0];
    final int top = mParentInWindow[1] - mRootInWindow[1] - above;
    final int right = left + parent.getWidth();
    final int bottom = top + parent.getHeight() + above;
    if (mCanvasView.getLeft() != left || mCanvasView.getTop() != top
        || mCanvasView.getRight() != right || mCanvasView.getBottom() != bottom) {
      mCanvasView.layout(left, top, right, bottom);
    }
    return true;
  }

  private void drawPreviews(Canvas canvas) {
    final PreviewPopupTheme theme = mTheme;
    if (theme == null) return;
    final Drawable background =
        sMirzaShape == SHAPE_ROUND
            ? round(theme.getPreviewKeyBackground())
            : theme.getPreviewKeyBackground();
    mPaint.setColor(theme.getPreviewKeyTextColor());
    mPaint.setTypeface(theme.getKeyStyle());
    for (Preview p : mShown.values()) {
      if (background != null) {
        background.setBounds(p.bounds);
        background.draw(canvas);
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
            p.label.length() > 1 && !com.anysoftkeyboard.keyboards.AnyPopupKeyboard.mirzaIsMarkLabel(p.label)
                ? theme.getPreviewLabelTextSize()
                : theme.getPreviewKeyTextSize());
        final float baseline =
            (p.bounds.top + p.textBottom) / 2f - (mPaint.descent() + mPaint.ascent()) / 2;
        canvas.drawText(p.label, 0, p.label.length(), p.bounds.centerX(), baseline, mPaint);
      }
    }
  }

  /** [source] with corners as round as the bubble allows; the theme's own drawable is not changed. */
  private Drawable round(Drawable source) {
    if (!(source instanceof android.graphics.drawable.GradientDrawable)) return source;
    if (mRoundSource != source) {
      mRoundSource = source;
      final Drawable.ConstantState state = source.getConstantState();
      mRound = state == null ? source : state.newDrawable().mutate();
      if (mRound instanceof android.graphics.drawable.GradientDrawable) {
        // A radius larger than half the box is clamped by GradientDrawable: a pill or a circle.
        ((android.graphics.drawable.GradientDrawable) mRound).setCornerRadius(10000f);
      }
    }
    return mRound;
  }

  @Override
  public void hidePreviewForKey(Keyboard.Key key) {
    mHandler.removeCallbacksAndMessages(key);
    mHandler.postAtTime(
        () -> {
          if (mShown.remove(key) != null) com.anysoftkeyboard.mirza.MirzaDiag.preview(false, mShown.size());
          if (mCanvasView != null) mCanvasView.invalidate();
        },
        key,
        android.os.SystemClock.uptimeMillis() + HIDE_DELAY_MS);
  }

  @Override
  public void cancelAllPreviews() {
    mHandler.removeCallbacksAndMessages(null);
    if (!mShown.isEmpty()) com.anysoftkeyboard.mirza.MirzaDiag.preview(false, 0);
    mShown.clear();
    // Called on shift and keyboard changes too. The empty overlay stays attached to the decor.
    if (mCanvasView != null) mCanvasView.invalidate();
  }

  @Override
  public void destroy() {
    cancelAllPreviews();
    if (mRoot != null) mRoot.getOverlay().remove(mCanvasView);
    mRoot = null;
    mCanvasView = null;
  }
}
