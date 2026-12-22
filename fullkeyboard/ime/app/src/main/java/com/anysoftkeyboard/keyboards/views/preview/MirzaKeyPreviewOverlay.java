package com.anysoftkeyboard.keyboards.views.preview;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import androidx.annotation.VisibleForTesting;
import com.anysoftkeyboard.keyboards.Keyboard;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Draws the key bubble over the IME content, using the existing window's decor. A separate
 * transparent window adds a second surface and RenderThread synchronization to each preview frame.
 *
 * <p>The bubble appears with the press and goes with the release, with no delay and no animation (owner, 21 Dec
 * 2026). Its look is {@link #sMirzaStyle}, one row of Mirza's table per layout template; with no row set, the theme's
 * own look is drawn (ASK's "extend" bubble or a bubble above the key).
 */
public class MirzaKeyPreviewOverlay implements KeyPreviewsController {
  /**
   * After the finger lifts the bubble stays this long (owner, 21 Dec 2026: with no delay at all the bubble flickers
   * on a quick tap; 10 ms keeps it for one more frame).
   */
  public static final long HIDE_DELAY_MS = 10;

  /**
   * How long the bubble stays after the finger lifts, in milliseconds; 0: it goes at once. Set by Mirza's settings
   * (owner, 22 Dec 2026: the person chooses), read on each release.
   */
  public static volatile long sMirzaHideDelayMs = HIDE_DELAY_MS;

  /** The shadow under a bubble whose style asks for one. */
  private static final int SHADOW_COLOR = 0x40000000;

  /** The look of the bubble; set by Mirza's settings (MirzaKeyPreviewStyles), read on each press. */
  public static volatile MirzaKeyPreviewStyle sMirzaStyle;

  private final Context mContext;
  private final Map<Keyboard.Key, Preview> mShown = new LinkedHashMap<>();
  /** Bubbles that went, kept for the next press so a press makes no new object. */
  private final ArrayList<Preview> mSpare = new ArrayList<>();
  private final int[] mParentInWindow = new int[2];
  private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint mFill = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint mStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path mPath = new Path();
  private final int[] mRootInWindow = new int[2];
  private ViewGroup mRoot;
  private View mCanvasView;
  private PreviewPopupTheme mTheme;
  /** Where the overlay's top-left sits in the keyboard view's coordinates (it starts above the keys). */
  private int mTopInParent;
  /** The top of the window in the overlay's coordinates: a styled bubble does not go above it. */
  private int mMinTop;

  private static final class Preview {
    CharSequence label;
    boolean leaving;
    /** Counts the releases: a release's wait removes the bubble only when no later release followed. */
    int releases;
    Drawable icon;
    int textBottom;
    final Rect bounds = new Rect();
    /** The key under a styled bubble, in the overlay's coordinates (the balloon's lower part). */
    final Rect key = new Rect();
    /** The row of the table this bubble was placed with; null for the theme's look. */
    MirzaKeyPreviewStyle style;
  }

  public MirzaKeyPreviewOverlay(Context context) {
    mContext = context;
    mPaint.setTextAlign(Paint.Align.CENTER);
    mStroke.setStyle(Paint.Style.STROKE);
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
    final MirzaKeyPreviewStyle style = sMirzaStyle;
    final float density = parent.getResources().getDisplayMetrics().density;
    if (!ensureOverlay(parent, key.height, style, density)) return;
    Preview preview = mShown.get(key);
    if (preview == null) {
      preview = mSpare.isEmpty() ? new Preview() : mSpare.remove(mSpare.size() - 1);
      mShown.put(key, preview);
      com.anysoftkeyboard.mirza.MirzaDiag.preview(true, mShown.size());
    }
    preview.leaving = false;
    preview.label = label;
    preview.icon = icon;
    preview.style = style;
    final int keyTop = key.y - mTopInParent;
    if (style != null) {
      // Mirza's table: a box of a fixed size above the key, whatever the key's width.
      style.place(preview.bounds, density, key.x, keyTop, key.width, parent.getWidth(), mMinTop);
      preview.key.set(key.x, keyTop, key.x + key.width, keyTop + key.height);
      preview.textBottom = preview.bounds.bottom;
    } else {
      // Like ASK's "extend" bubble: the key itself plus one key height above it; the letter sits in the upper part.
      // Other themes: a bubble just above the key.
      final boolean extend =
          theme.getPreviewAnimationType() == PreviewPopupTheme.ANIMATION_STYLE_EXTEND;
      final int top = keyTop - key.height;
      final int bottom = extend ? keyTop + key.height : keyTop;
      preview.bounds.set(key.x, top, key.x + key.width, bottom);
      preview.textBottom = top + key.height;
    }
    mCanvasView.invalidate();
  }

  /** The decor covers the area above the keys too. Its overlay does not take touch or layout space. */
  private boolean ensureOverlay(
      View parent, int keyHeight, MirzaKeyPreviewStyle style, float density) {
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
    final int above = style != null ? style.reachAboveKey(density) : keyHeight + keyHeight / 4;
    mTopInParent = -above;
    final int left = mParentInWindow[0] - mRootInWindow[0];
    final int top = mParentInWindow[1] - mRootInWindow[1] - above;
    final int right = left + parent.getWidth();
    final int bottom = top + parent.getHeight() + above;
    mMinTop = Math.max(0, -top);
    if (mCanvasView.getLeft() != left || mCanvasView.getTop() != top
        || mCanvasView.getRight() != right || mCanvasView.getBottom() != bottom) {
      mCanvasView.layout(left, top, right, bottom);
    }
    return true;
  }

  private void drawPreviews(Canvas canvas) {
    final PreviewPopupTheme theme = mTheme;
    if (theme == null) return;
    final Drawable background = theme.getPreviewKeyBackground();
    mPaint.setTypeface(theme.getKeyStyle());
    final DisplayMetrics metrics = mContext.getResources().getDisplayMetrics();
    for (Preview p : mShown.values()) {
      final MirzaKeyPreviewStyle style = p.style;
      final boolean single =
          p.label == null
              || p.label.length() <= 1
              || com.anysoftkeyboard.keyboards.AnyPopupKeyboard.mirzaIsMarkLabel(p.label);
      if (style != null) {
        // A theme with light letters is a dark theme.
        final boolean dark = isLight(theme.getPreviewKeyTextColor());
        drawBox(canvas, p, style, dark, metrics.density);
        mPaint.setColor(dark ? style.textDark : style.textLight);
        final float size = style.textPx(metrics.density, metrics.scaledDensity);
        mPaint.setTextSize(single ? size : size * 2 / 3);
        if (p.label != null) {
          // A long label (a word on the key) is made smaller until it is inside the box.
          final float room = p.bounds.width() * 0.84f;
          final float width = mPaint.measureText(p.label, 0, p.label.length());
          if (width > room) mPaint.setTextSize(mPaint.getTextSize() * room / width);
        }
      } else {
        if (background != null) {
          background.setBounds(p.bounds);
          background.draw(canvas);
        }
        mPaint.setColor(theme.getPreviewKeyTextColor());
        mPaint.setTextSize(
            single ? theme.getPreviewKeyTextSize() : theme.getPreviewLabelTextSize());
      }
      if (p.icon != null) {
        final int w = Math.min(p.icon.getIntrinsicWidth(), p.bounds.width());
        final int h = Math.min(p.icon.getIntrinsicHeight(), p.bounds.height());
        final int left = p.bounds.centerX() - w / 2;
        final int top = (p.bounds.top + p.textBottom) / 2 - h / 2;
        p.icon.setBounds(left, top, left + w, top + h);
        p.icon.draw(canvas);
      } else if (p.label != null) {
        final float baseline = baseline(p.bounds.top, p.textBottom, mPaint);
        canvas.drawText(p.label, 0, p.label.length(), p.bounds.centerX(), baseline, mPaint);
      }
    }
  }

  /** The baseline that puts the font's line (ascent to descent) in the middle of top..bottom. */
  @VisibleForTesting
  static float baseline(int top, int bottom, Paint paint) {
    return (top + bottom) / 2f - (paint.descent() + paint.ascent()) / 2;
  }

  private static boolean isLight(int color) {
    return (Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114) / 1000
        > 127;
  }

  private void drawBox(
      Canvas canvas, Preview p, MirzaKeyPreviewStyle style, boolean dark, float density) {
    mFill.setColor(dark ? style.backgroundDark : style.backgroundLight);
    if (style.shadowDp > 0) {
      mFill.setShadowLayer(
          style.shadowDp * density, 0, style.shadowDp * density / 2, SHADOW_COLOR);
    } else {
      mFill.clearShadowLayer();
    }
    final int border = dark ? style.borderDark : style.borderLight;
    final boolean edge = border != 0 && style.borderDp > 0;
    if (edge) {
      mStroke.setColor(border);
      mStroke.setStrokeWidth(style.borderDp * density);
    }
    final Rect b = p.bounds;
    final float r = Math.min(style.cornerDp * density, Math.min(b.width(), b.height()) / 2f);
    if (style.shape == MirzaKeyPreviewStyle.SHAPE_BALLOON) {
      balloon(b, p.key, r);
      canvas.drawPath(mPath, mFill);
      if (edge) canvas.drawPath(mPath, mStroke);
    } else {
      canvas.drawRoundRect(b.left, b.top, b.right, b.bottom, r, r, mFill);
      if (edge) canvas.drawRoundRect(b.left, b.top, b.right, b.bottom, r, r, mStroke);
    }
  }

  /** The balloon's outline in {@link #mPath}: the box, a neck that narrows to the key, and the key itself. */
  private void balloon(Rect b, Rect k, float r) {
    final float d = 2 * r;
    final float kr = Math.min(r, k.width() / 4f);
    final float kd = 2 * kr;
    final float neckTop = b.bottom - r;
    final float neckBottom = Math.max(k.top, neckTop);
    final float neckMiddle = (neckTop + neckBottom) / 2;
    mPath.rewind();
    mPath.moveTo(b.left + r, b.top);
    mPath.lineTo(b.right - r, b.top);
    mPath.arcTo(b.right - d, b.top, b.right, b.top + d, -90, 90, false);
    mPath.lineTo(b.right, neckTop);
    mPath.cubicTo(b.right, neckMiddle, k.right, neckMiddle, k.right, neckBottom);
    mPath.lineTo(k.right, k.bottom - kr);
    mPath.arcTo(k.right - kd, k.bottom - kd, k.right, k.bottom, 0, 90, false);
    mPath.lineTo(k.left + kr, k.bottom);
    mPath.arcTo(k.left, k.bottom - kd, k.left + kd, k.bottom, 90, 90, false);
    mPath.lineTo(k.left, neckBottom);
    mPath.cubicTo(k.left, neckMiddle, b.left, neckMiddle, b.left, neckTop);
    mPath.lineTo(b.left, b.top + r);
    mPath.arcTo(b.left, b.top, b.left + d, b.top + d, 180, 90, false);
    mPath.close();
  }

  @Override
  public void hidePreviewForKey(Keyboard.Key key) {
    final Preview gone = mShown.get(key);
    if (gone == null) return;
    final long delay = sMirzaHideDelayMs;
    if (delay <= 0 || mCanvasView == null) {
      removeNow(key, gone);
      return;
    }
    gone.leaving = true;
    final int release = ++gone.releases;
    mCanvasView.postDelayed(
        () -> {
          // A new press on the same key in the meantime keeps the bubble (its own release removes it).
          if (gone.leaving && gone.releases == release && mShown.get(key) == gone) removeNow(key, gone);
        },
        delay);
  }

  private void removeNow(Keyboard.Key key, Preview gone) {
    mShown.remove(key);
    recycle(gone);
    com.anysoftkeyboard.mirza.MirzaDiag.preview(false, mShown.size());
    if (mCanvasView != null) mCanvasView.invalidate();
  }

  private void recycle(Preview preview) {
    preview.label = null;
    preview.leaving = false;
    preview.icon = null;
    preview.style = null;
    mSpare.add(preview);
  }

  @Override
  public void cancelAllPreviews() {
    if (!mShown.isEmpty()) com.anysoftkeyboard.mirza.MirzaDiag.preview(false, 0);
    for (Preview p : mShown.values()) recycle(p);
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

  /** How many bubbles are on screen now. */
  @VisibleForTesting
  public int shownCount() {
    return mShown.size();
  }

  /** Where the bubble of {@code key} is, in the keyboard view's coordinates; null when it has none. */
  @VisibleForTesting
  public Rect boundsInKeyboard(Keyboard.Key key) {
    final Preview p = mShown.get(key);
    if (p == null) return null;
    final Rect r = new Rect(p.bounds);
    r.offset(0, mTopInParent);
    return r;
  }
}
