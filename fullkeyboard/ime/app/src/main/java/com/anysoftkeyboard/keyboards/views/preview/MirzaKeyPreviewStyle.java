package com.anysoftkeyboard.keyboards.views.preview;

import android.graphics.Rect;

/**
 * The look of the touched-letter box for one layout template (owner, 21 Dec 2026, card «شکل جعبه‌ی حرف هنگام لمس»).
 * The numbers live in one table, MirzaKeyPreviewStyles in the mirza module; this class only holds a row and places the
 * box. Every size is in dp or sp, so the box does not follow the key's width.
 */
public final class MirzaKeyPreviewStyle {
  /** A rounded box (a circle when the corner is half the width) that stands free above the key. */
  public static final int SHAPE_BOX = 0;

  /**
   * A box above the key joined to the key by a neck, the key itself covered (the iPhone's balloon). The part over the
   * key is as wide as the key; a key wider than the box (landscape, tablets) widens the box to the key.
   */
  public static final int SHAPE_BALLOON = 1;

  /** No text is larger than this share of the box's smaller side (large font scale). */
  static final float MAX_TEXT_SHARE = 0.72f;

  public int shape = SHAPE_BOX;
  public float widthDp;
  public float heightDp;
  public float cornerDp;

  /** From the box's bottom edge to the key's top edge; for a balloon, the height of the neck. */
  public float gapAboveKeyDp;

  public float textSp;

  /** The box is moved sideways to stay this far inside the keyboard's left and right edges. */
  public boolean clampToScreenEdge = true;

  public float edgeMarginDp;

  /** Blur of the shadow under the box; 0 for none. */
  public float shadowDp;

  /** Width of the line around the box; drawn when the border colour is not 0. */
  public float borderDp;

  public int backgroundDark;
  public int borderDark;
  public int textDark;
  public int backgroundLight;
  public int borderLight;
  public int textLight;

  /** A copy, for a variant of a table row (high contrast). */
  public MirzaKeyPreviewStyle copy() {
    final MirzaKeyPreviewStyle c = new MirzaKeyPreviewStyle();
    c.shape = shape;
    c.widthDp = widthDp;
    c.heightDp = heightDp;
    c.cornerDp = cornerDp;
    c.gapAboveKeyDp = gapAboveKeyDp;
    c.textSp = textSp;
    c.clampToScreenEdge = clampToScreenEdge;
    c.edgeMarginDp = edgeMarginDp;
    c.shadowDp = shadowDp;
    c.borderDp = borderDp;
    c.backgroundDark = backgroundDark;
    c.borderDark = borderDark;
    c.textDark = textDark;
    c.backgroundLight = backgroundLight;
    c.borderLight = borderLight;
    c.textLight = textLight;
    return c;
  }

  /**
   * Puts the box in {@code out}, in the coordinates of the key: centred over the key, its bottom edge {@link
   * #gapAboveKeyDp} above {@code keyTop}, kept inside 0..{@code viewWidth} (when {@link #clampToScreenEdge}) and not
   * above {@code minTop} (the top of the window).
   */
  public void place(
      Rect out, float density, int keyX, int keyTop, int keyWidth, int viewWidth, int minTop) {
    int width = Math.round(widthDp * density);
    if (shape == SHAPE_BALLOON && width < keyWidth) width = keyWidth;
    final int height = Math.round(heightDp * density);
    int left = keyX + keyWidth / 2 - width / 2;
    if (clampToScreenEdge) {
      final int margin = Math.round(edgeMarginDp * density);
      if (left + width > viewWidth - margin) left = viewWidth - margin - width;
      if (left < margin) left = margin;
    }
    int top = keyTop - Math.round(gapAboveKeyDp * density) - height;
    if (top < minTop) top = minTop;
    out.set(left, top, left + width, top + height);
  }

  /** The letter's size in pixels: {@link #textSp} at the person's font scale, held inside the box. */
  public float textPx(float density, float scaledDensity) {
    return Math.min(
        textSp * scaledDensity, MAX_TEXT_SHARE * Math.min(widthDp, heightDp) * density);
  }

  /** How far above the key the box and its shadow reach, in pixels. */
  int reachAboveKey(float density) {
    return (int) Math.ceil((heightDp + gapAboveKeyDp + 2 * shadowDp + borderDp + 1) * density);
  }
}
