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

import static com.menny.android.anysoftkeyboard.AnyApplication.getKeyboardThemeFactory;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Paint.Align;
import android.graphics.Paint.FontMetrics;
import android.graphics.Rect;
import android.graphics.RenderNode;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.NinePatchDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.text.Layout.Alignment;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Toast;
import androidx.annotation.CallSuper;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.collection.ArrayMap;
import com.anysoftkeyboard.addons.AddOn;
import com.anysoftkeyboard.addons.DefaultAddOn;
import com.anysoftkeyboard.api.KeyCodes;
import com.anysoftkeyboard.base.utils.CompatUtils;
import com.anysoftkeyboard.base.utils.Logger;
import com.anysoftkeyboard.ime.InputViewBinder;
import com.anysoftkeyboard.keyboards.AnyKeyboard;
import com.anysoftkeyboard.keyboards.AnyKeyboard.AnyKey;
import com.anysoftkeyboard.keyboards.GenericKeyboard;
import com.anysoftkeyboard.keyboards.Keyboard;
import com.anysoftkeyboard.keyboards.KeyboardSwitcher;
import com.anysoftkeyboard.keyboards.KeyboardDimens;
import com.anysoftkeyboard.keyboards.KeyboardSupport;
import com.anysoftkeyboard.keyboards.views.preview.KeyPreviewsController;
import com.anysoftkeyboard.keyboards.views.preview.NullKeyPreviewsManager;
import com.anysoftkeyboard.keyboards.views.preview.PreviewPopupTheme;
import com.anysoftkeyboard.overlay.OverlayData;
import com.anysoftkeyboard.overlay.OverlayDataImpl;
import com.anysoftkeyboard.overlay.ThemeOverlayCombiner;
import com.anysoftkeyboard.overlay.ThemeResourcesHolder;
import com.anysoftkeyboard.prefs.AnimationsLevel;
import com.anysoftkeyboard.prefs.RxSharedPrefs;
import com.anysoftkeyboard.rx.GenericOnError;
import com.anysoftkeyboard.theme.KeyboardTheme;
import com.anysoftkeyboard.utils.EmojiUtils;
import com.menny.android.anysoftkeyboard.AnyApplication;
import com.menny.android.anysoftkeyboard.BuildConfig;
import com.menny.android.anysoftkeyboard.R;
import io.reactivex.Observable;
import io.reactivex.disposables.CompositeDisposable;
import io.reactivex.subjects.BehaviorSubject;
import io.reactivex.subjects.Subject;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

public class AnyKeyboardViewBase extends View implements InputViewBinder, PointerTracker.UIProxy {
  /** Mirza: the floating keyboard's width in pixels; 0 while the keyboard is docked. */
  public static int sMirzaBoxWidth;


  /**
   * Mirza (A7 review 1; owner, 27 Nov): how long space is held before its own long press, while a space-bar slide is
   * set. A finger that rests a moment and then slides still slides ("hold the space bar and move").
   */
  public static final int MIRZA_SPACE_HOLD_MS = 600;

  /**
   * Mirza (owner, 14 Dec 2026): a held key (backspace) repeats no sooner than this, whatever the long-press delay. A
   * deliberate press of 350 ms deleted two characters. AOSP's keyboard waits 400 ms (config_key_repeat_start_timeout).
   */
  static final int MIRZA_KEY_REPEAT_START_MS = 400;

  /**
   * Mirza: the key font size setting, a factor on the theme's letter and label size. Read when a theme is set on a
   * view (not while drawing); the key height does not depend on it. Set by the Mirza app from its settings.
   */
  public static volatile float sMirzaKeyTextScale = 1f;
  /** Mirza (owner, 6 Dec 2026): show/hide key boxes around letter keys (Samsung default: true, Google default: false). */
  public static volatile boolean sMirzaShowKeyBorders = true;
  private boolean mMirzaLastDrawnKeyBorders = true;
  private boolean mMirzaLastDrawnSoftIcons = false;
  private Drawable mMirzaSoftHalfSpace;
  /** Mirza (owner, 6 Dec 2026): draw < > arrows on spacebar only when space-slide switches language (Samsung mode). */
  public static volatile boolean sMirzaShowSpaceLanguageArrows = true;
  private boolean mMirzaLastDrawnSpaceLanguageArrows = true;
  /**
   * Mirza (owner, 19 Dec 2026): soft, Samsung-like shift and half-space icons while the Samsung layout template is
   * chosen. Set by the Mirza app from its settings.
   */
  public static volatile boolean sMirzaSoftIcons = false;
  /** Cache slot of the soft shift icon in {@link #mKeysIcons}, apart from every key code. */
  private static final int MIRZA_SOFT_SHIFT_SLOT = Integer.MIN_VALUE + 1;
  // Miscellaneous constants
  public static final int NOT_A_KEY = -1;
  static final String TAG = "ASKKbdViewBase";
  private static final int[] ACTION_KEY_TYPES =
      new int[] {
        com.anysoftkeyboard.api.R.attr.action_done,
        com.anysoftkeyboard.api.R.attr.action_search,
        com.anysoftkeyboard.api.R.attr.action_go
      };
  private static final int[] KEY_TYPES =
      new int[] {
        com.anysoftkeyboard.api.R.attr.key_type_function,
        com.anysoftkeyboard.api.R.attr.key_type_action
      };
  private static final long TWO_FINGERS_LINGER_TIME = 30;
  protected final DefaultAddOn mDefaultAddOn;

  /** The canvas for the above mutable keyboard bitmap */
  // private Canvas mCanvas;
  protected final Paint mPaint;

  @NonNull protected final KeyboardDimensFromTheme mKeyboardDimens = new KeyboardDimensFromTheme();

  protected final PreviewPopupTheme mPreviewPopupTheme = new PreviewPopupTheme();
  protected final KeyPressTimingHandler mKeyPressTimingHandler;
  // TODO: Let the PointerTracker class manage this pointer queue
  final PointerQueue mPointerQueue = new PointerQueue();
  // Timing constants
  private final int mKeyRepeatInterval;
  /* keys icons */
  private final SparseArray<DrawableBuilder> mKeysIconBuilders = new SparseArray<>(64);
  private final SparseArray<Drawable> mKeysIcons = new SparseArray<>(64);

  @NonNull
  protected final PointerTracker.SharedPointerTrackersData mSharedPointerTrackersData =
      new PointerTracker.SharedPointerTrackersData();

  private final SparseArray<PointerTracker> mPointerTrackers = new SparseArray<>();
  @NonNull private final KeyDetector mKeyDetector;

  /** The dirty region in the keyboard bitmap */
  private final Rect mDirtyRect = new Rect();

  private final Rect mKeyBackgroundPadding;
  private final Rect mClipRegion = new Rect(0, 0, 0, 0);
  private final Map<TextWidthCacheKey, TextWidthCacheValue> mTextWidthCache = new ArrayMap<>();
  protected final CompositeDisposable mDisposables = new CompositeDisposable();

  /** Listener for {@link OnKeyboardActionListener}. */
  protected OnKeyboardActionListener mKeyboardActionListener;

  @Nullable private KeyboardTheme mLastSetTheme = null;

  /** Notes if the keyboard just changed, so that we could possibly reallocate the mBuffer. */
  protected boolean mKeyboardChanged;

  public static final float DEFAULT_BACKGROUND_DIM_AMOUNT = 0.5f;

  protected float mBackgroundDimAmount = DEFAULT_BACKGROUND_DIM_AMOUNT;
  protected float mOriginalVerticalCorrection;
  protected CharSequence mNextAlphabetKeyboardName;
  protected CharSequence mNextSymbolsKeyboardName;
  int mSwipeVelocityThreshold;
  int mSwipeXDistanceThreshold;
  int mSwipeYDistanceThreshold;
  int mSwipeSpaceXDistanceThreshold;
  int mKeyboardActionType = EditorInfo.IME_ACTION_UNSPECIFIED;
  private KeyDrawableStateProvider mDrawableStatesProvider;
  // XML attribute
  private float mKeyTextSize;
  private FontMetrics mTextFontMetrics;
  private Typeface mKeyTextStyle = Typeface.DEFAULT;
  private float mLabelTextSize;
  private FontMetrics mLabelFontMetrics;
  private float mKeyboardNameTextSize;
  private FontMetrics mKeyboardNameFontMetrics;
  private float mHintTextSize;
  float mHintTextSizeMultiplier;
  private FontMetrics mHintTextFontMetrics;
  private int mThemeHintLabelAlign;
  private int mThemeHintLabelVAlign;
  private int mShadowColor;
  private int mShadowRadius;
  private int mShadowOffsetX;
  private int mShadowOffsetY;
  // Main keyboard
  private AnyKeyboard mKeyboard;

  // Mirza number pads (owner, 3 Dec, his Samsung picture; replaces the 29 Nov hairline grid): each key is its own
  // rounded tile, PAD_GAP_DP apart and from the edges; digits one colour, the other keys a darker one; enter says what
  // the field does; a phone field shows the letters beside each digit. The keys themselves still touch, so every point
  // of the pad is a tap on the nearest key.
  private static final float PAD_GAP_DP = 6f;
  private static final float PAD_RADIUS_DP = 8f;
  private final Paint mMirzaPadPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint mMirzaPadText = new Paint(Paint.ANTI_ALIAS_FLAG);

  /** The gap between two tiles, and between a tile and the pad's edge, in pixels. */
  public float mirzaPadGap() {
    return PAD_GAP_DP * getResources().getDisplayMetrics().density;
  }

  /**
   * The tile of a key at [x],[y] of [w] x [h] on a pad of [width] x [height]: the pad maps onto a frame [left], [top],
   * [right] and [bottom] in from its edges, and each tile ends [gap] before the next one starts, so the gaps are equal and
   * each tile stays inside its key (when no margin is larger than [gap]).
   */
  public static android.graphics.RectF mirzaPadTile(
      int x, int y, int w, int h, int width, int height, float gap, float left, float top, float right, float bottom) {
    final float sx = (width - left - right + gap) / width;
    final float sy = (height - top - bottom + gap) / height;
    return new android.graphics.RectF(left + x * sx, top + y * sy, left + (x + w) * sx - gap, top + (y + h) * sy - gap);
  }

  /**
   * [key]'s tile in keyboard coordinates. The view's own padding already lies between the pad and the screen's edges,
   * so the outer margins are what it lacks of one gap (review, 3 Dec): on the screen every margin is one gap.
   */
  public android.graphics.RectF mirzaPadTileOf(Keyboard.Key key) {
    final float gap = mirzaPadGap();
    return mirzaPadTile(key.x, key.y, key.width, key.height, mKeyboard.getMinWidth(), mKeyboard.getHeight(), gap,
        Math.max(0f, gap - getPaddingLeft()), Math.max(0f, gap - getPaddingTop()),
        Math.max(0f, gap - getPaddingRight()), Math.max(0f, gap - mirzaPadPaddingBottom()));
  }

  /**
   * The theme's own bottom padding: the extra room the view may add below it is the system bar's (gesture handle), not
   * part of the pad, so the bottom margin is counted above it.
   */
  public int mirzaPadPaddingBottom() {
    return Math.min(getPaddingBottom(), (int) getThemedKeyboardDimens().getPaddingBottom());
  }

  /**
   * True when a [tile] would not stand out from the keyboard [background] behind it (the white tile on the white
   * high-contrast theme, the near-black ones on black): it is then drawn with an edge. Null background: unknown, none.
   */
  public static boolean mirzaPadNeedsEdge(int tile, @Nullable Integer background) {
    if (background == null) return false;
    final double bg = 0.299 * Color.red(background) + 0.587 * Color.green(background) + 0.114 * Color.blue(background);
    final double t = 0.299 * Color.red(tile) + 0.587 * Color.green(tile) + 0.114 * Color.blue(tile);
    return bg <= 5 || bg >= 250 || Math.abs(bg - t) < 12;
  }

  /** The side text's size, made smaller so [measured] (at [size]) fits in the room right of the digit. */
  public static float mirzaPadSideTextSize(float size, float measured, float tileWidth) {
    final float room = 0.36f * tileWidth;
    return measured > room ? size * room / measured : size;
  }

  /**
   * {digit, other keys, accent} tile and text colours, as on Samsung, for a light or a dark theme. The dark other-keys
   * tile sits halfway between the digits and the keyboard (#1A1C1E): at #232528 it was so close to the keyboard that
   * each such key got a white edge and the pad looked like an old calculator (Ali, 5 Dec).
   */
  public static int[] mirzaPadColors(boolean dark) {
    return dark
        ? new int[] {0xFF3B3E43, 0xFF2B2D31, 0xFF8AB4F8}
        : new int[] {0xFFFFFFFF, 0xFFCDD1D8, 0xFF1A73E8};
  }

  private boolean mirzaPadDark() {
    final int text = mThemeOverlayCombiner.getThemeResources().getKeyTextColor().getDefaultColor();
    return (0.299 * Color.red(text) + 0.587 * Color.green(text) + 0.114 * Color.blue(text)) > 128;
  }

  /** The colour of [key]'s tile: digits one colour, every other key (backspace, enter, signs, space) a darker one. */
  public int mirzaPadTileColor(Keyboard.Key key) {
    final int code = key.getPrimaryCode();
    return mirzaPadColors(mirzaPadDark())[code > 0 && Character.isDigit(code) ? 0 : 1];
  }

  /** What enter says on a pad when the field gives an action; null keeps the arrow. */
  @Nullable
  public String mirzaPadEnterWord() {
    switch (mKeyboardActionType) {
      case EditorInfo.IME_ACTION_DONE:
        return "تمام";
      case EditorInfo.IME_ACTION_NEXT:
        return "بعدی";
      case EditorInfo.IME_ACTION_GO:
        return "برو";
      case EditorInfo.IME_ACTION_SEARCH:
        return "جستجو";
      case EditorInfo.IME_ACTION_SEND:
        return "بفرست";
      case EditorInfo.IME_ACTION_PREVIOUS:
        return "قبلی";
      default:
        return null;
    }
  }

  /** The letters a phone pad shows beside a digit (2 ABC … 9 WXYZ); null on the other pads and keys. */
  @Nullable
  public static String mirzaPadLetters(@Nullable String keyboardId, int code) {
    if (!"phone_symbols_keyboard".equals(keyboardId) || code < '2' || code > '9') return null;
    return new String[] {"ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ"}[code - '2'];
  }

  /**
   * Where a pad key's side text (its letters, or the «+» of «0») is drawn, as a box of [textWidth] x [textHeight]
   * inside a [keyWidth] x [keyHeight] tile: right of the digit, centred on 0.68 of the width, in the middle of the
   * height (owner, 3 Dec: as Samsung shows «0 +»).
   */
  public static android.graphics.RectF mirzaPadHintBox(int keyWidth, int keyHeight, float textWidth, float textHeight) {
    final float cx = 0.68f * keyWidth;
    final float cy = keyHeight / 2f;
    return new android.graphics.RectF(cx - textWidth / 2, cy - textHeight / 2, cx + textWidth / 2, cy + textHeight / 2);
  }

  /** Draws a pad key whole (tile, then its digit, word, sign or icon); the canvas is at the key's corner. */
  private void mirzaDrawPadKey(Canvas canvas, AnyKey key, Paint paint, int[] state, int textColor) {
    final float density = getResources().getDisplayMetrics().density;
    final android.graphics.RectF tile = mirzaPadTileOf(key);
    tile.offset(-key.x, -key.y);
    final boolean dark = mirzaPadDark();
    int colour = mirzaPadTileColor(key);
    for (int s : state) {
      if (s == android.R.attr.state_pressed) colour = mirzaBlend(colour, textColor, 0.18f);
    }
    mMirzaPadPaint.setColor(colour);
    mMirzaPadPaint.setStyle(Paint.Style.FILL);
    final float radius = PAD_RADIUS_DP * density;
    canvas.drawRoundRect(tile, radius, radius, mMirzaPadPaint);
    final Drawable behind = getBackground();
    if (mirzaPadNeedsEdge(colour, behind instanceof android.graphics.drawable.ColorDrawable
        ? ((android.graphics.drawable.ColorDrawable) behind).getColor() : null)) {
      final float edge = Math.max(1f, density);
      mMirzaPadPaint.setStyle(Paint.Style.STROKE);
      mMirzaPadPaint.setStrokeWidth(edge);
      mMirzaPadPaint.setColor(textColor);
      final android.graphics.RectF inner = new android.graphics.RectF(tile);
      inner.inset(edge / 2, edge / 2);
      canvas.drawRoundRect(inner, radius, radius, mMirzaPadPaint);
      mMirzaPadPaint.setStyle(Paint.Style.FILL);
    }

    final String word = key.getPrimaryCode() == KeyCodes.ENTER ? mirzaPadEnterWord() : null;
    final CharSequence label = word != null ? word : key.label;
    if (TextUtils.isEmpty(label)) {
      final Drawable icon = getIconToDrawForKey(key, false);
      if (icon == null) return;
      final int w = icon.getIntrinsicWidth();
      final int h = icon.getIntrinsicHeight();
      final int left = Math.round(tile.centerX() - w / 2f);
      final int top = Math.round(tile.centerY() - h / 2f);
      icon.setBounds(left, top, left + w, top + h);
      com.anysoftkeyboard.mirza.MirzaKeyIcon.tint(key, icon, textColor);
      icon.draw(canvas);
      return;
    }
    String side = mirzaPadLetters(mKeyboard.getKeyboardId(), key.getPrimaryCode());
    if (side == null && key.hintLabel != null && key.hintLabel.length() > 0) side = key.hintLabel.toString();
    final Paint text = mMirzaPadText;
    text.setTypeface(mCustomRegularTypeface != null ? mCustomRegularTypeface : Typeface.DEFAULT);
    text.setTextAlign(Align.CENTER);
    text.setColor(word != null ? mirzaPadColors(dark)[2] : textColor);
    final String main = label.toString();
    float size = Math.min(mKeyTextSize, tile.height() * 0.45f);
    if (main.length() > 1) size *= 0.75f;
    text.setTextSize(size);
    final float room = (side != null ? 0.5f : 0.85f) * tile.width();
    final float measured = text.measureText(main);
    if (measured > room) text.setTextSize(size * room / measured);
    final float x = tile.left + (side != null ? 0.3f : 0.5f) * tile.width();
    final FontMetrics fm = text.getFontMetrics();
    canvas.drawText(main, x, tile.centerY() - (fm.ascent + fm.descent) / 2, text);
    if (side == null) return;
    text.setTextSize(size * 0.5f);
    text.setTextSize(mirzaPadSideTextSize(size * 0.5f, text.measureText(side), tile.width()));
    text.setColor((textColor & 0x00FFFFFF) | 0x99000000);
    final FontMetrics sfm = text.getFontMetrics();
    final android.graphics.RectF box =
        mirzaPadHintBox((int) tile.width(), (int) tile.height(), text.measureText(side), sfm.descent - sfm.ascent);
    box.offset(tile.left, tile.top);
    canvas.drawText(side, box.centerX(), box.centerY() - (sfm.ascent + sfm.descent) / 2, text);
  }

  private static int mirzaBlend(int from, int to, float amount) {
    final float keep = 1f - amount;
    return 0xFF000000
        | (Math.round(Color.red(from) * keep + Color.red(to) * amount) << 16)
        | (Math.round(Color.green(from) * keep + Color.green(to) * amount) << 8)
        | Math.round(Color.blue(from) * keep + Color.blue(to) * amount);
  }

  /** The «فا | EN» line under the language key's globe (owner, 29 Nov, spec ن۲۰); null keeps the plain globe. */
  @Nullable
  private CharSequence mirzaLangCaption(Keyboard.Key key, int textColor) {
    if (key.getPrimaryCode() != KeyCodes.MODE_ALPHABET || mKeyboard == null) return null;
    // A symbols page names the letters it came from; the number pads have no language key (owner, 5 Dec).
    final boolean symbols = mKeyboard instanceof GenericKeyboard;
    if (symbols && KeyboardSwitcher.isMirzaPad(mKeyboard)) return null;
    final int faded = (textColor & 0x00FFFFFF) | (((textColor >>> 24) * 140 / 255) << 24);
    return com.anysoftkeyboard.mirza.MirzaLangKey.caption(
        symbols ? KeyboardSwitcher.sMirzaCurrentLettersLocale : mKeyboard.getDefaultDictionaryLocale(),
        KeyboardSwitcher.sMirzaLettersLocales,
        KeyboardSwitcher.sMirzaNextLettersLocale,
        faded);
  }

  private void mirzaDrawLangKey(
      Canvas canvas, Keyboard.Key key, Drawable globe, CharSequence caption, Paint paint) {
    final float density = getResources().getDisplayMetrics().density;
    final int innerTop = mKeyBackgroundPadding.top;
    final int innerHeight = key.height - mKeyBackgroundPadding.top - mKeyBackgroundPadding.bottom;
    final int innerLeft = mKeyBackgroundPadding.left;
    final int innerWidth = key.width - mKeyBackgroundPadding.left - mKeyBackgroundPadding.right;
    final int size = Math.round(Math.min(18 * density, innerHeight * 0.42f));
    final TextPaint text = new TextPaint(paint);
    text.setTypeface(mCustomRegularTypeface != null ? mCustomRegularTypeface : Typeface.DEFAULT);
    text.setTextSize(Math.min(11 * density * getResources().getConfiguration().fontScale, innerHeight * 0.26f));
    text.setShadowLayer(0, 0, 0, 0);
    text.setTextAlign(Paint.Align.LEFT); // the key paint centres each piece; the line is centred as a whole
    final float wide = android.text.Layout.getDesiredWidth(caption, text);
    if (wide > innerWidth - 2 * density) text.setTextSize(text.getTextSize() * (innerWidth - 2 * density) / wide);
    // left to right on every screen: «فا» stays on the left of «EN», as drawn
    final StaticLayout line =
        StaticLayout.Builder.obtain(caption, 0, caption.length(), text, Math.max(1, innerWidth))
            .setAlignment(Alignment.ALIGN_CENTER)
            .setTextDirection(android.text.TextDirectionHeuristics.LTR)
            .setIncludePad(false)
            .build();
    final float gap = 2 * density;
    final float top = innerTop + (innerHeight - size - gap - line.getHeight()) / 2f;
    final int globeX = innerLeft + (innerWidth - size) / 2;
    globe.setBounds(globeX, Math.round(top), globeX + size, Math.round(top) + size);
    globe.draw(canvas);
    globe.setBounds(0, 0, globe.getIntrinsicWidth(), globe.getIntrinsicHeight());
    canvas.save();
    canvas.translate(innerLeft, top + size + gap);
    line.draw(canvas);
    canvas.restore();
  }

  private CharSequence mKeyboardName;

  // Drawing
  private Keyboard.Key[] mKeys;

  /**
   * Mirza (owner, 14 Dec 2026: drawing as native and fast as possible). Android 10+ with hardware drawing: each key's
   * drawing is recorded once into its own RenderNode, which Android's native renderer replays; a key press records
   * only the keys that changed. Before this every frame recorded every key again (the dirty-rectangle code below is
   * ignored by hardware drawing: the clip is always the whole view), with a new StaticLayout for each long label.
   */
  @Nullable private RenderNode[] mKeyNodes;
  @Nullable private Keyboard.Key[] mKeyNodesFor;
  @Nullable private boolean[] mKeyNodeDirty;
  private boolean mKeyNodesAllDirty = true;
  private int mKeyNodesWidth;
  private int mKeyNodesHeight;

  /** A plain invalidate() may come from any change: every key is drawn again (invalidateKey marks only its key). */
  @Override
  public void invalidate() {
    mKeyNodesAllDirty = true;
    super.invalidate();
  }

  private void markKeyNodeDirty(Keyboard.Key key) {
    final Keyboard.Key[] keys = mKeyNodesFor;
    final boolean[] dirty = mKeyNodeDirty;
    if (keys == null || dirty == null) return;
    for (int i = 0; i < keys.length; i++) {
      if (keys[i] == key) {
        dirty[i] = true;
        return;
      }
    }
    mKeyNodesAllDirty = true;
  }
  private KeyPreviewsController mKeyPreviewsManager = new NullKeyPreviewsManager();
  private long mLastTimeHadTwoFingers = 0;

  private Keyboard.Key mInvalidatedKey;
  private boolean mTouchesAreDisabledTillLastFingerIsUp = false;
  private int mTextCaseForceOverrideType;
  private int mTextCaseType;

  protected boolean mAlwaysUseDrawText;

  private boolean mShowKeyboardNameOnKeyboard;
  private boolean mShowHintsOnKeyboard;
  private int mCustomHintGravity;
  private final float mDisplayDensity;
  protected final Subject<AnimationsLevel> mAnimationLevelSubject =
      BehaviorSubject.createDefault(AnimationsLevel.Some);
  private float mKeysHeightFactor = 1f;
  @NonNull protected OverlayData mThemeOverlay = new OverlayDataImpl();
  // overrideable theme resources
  private final ThemeOverlayCombiner mThemeOverlayCombiner = new ThemeOverlayCombiner();

  public AnyKeyboardViewBase(Context context, AttributeSet attrs) {
    this(
        context,
        attrs,
        com.anysoftkeyboard.addons.keyboardthemes.R.style.PlainLightAnySoftKeyboard);
  }

  public AnyKeyboardViewBase(Context context, AttributeSet attrs, int defStyle) {
    super(context, attrs, defStyle);
    setWillNotDraw(true /*starting with not-drawing. Once keyboard and theme are set we'll draw*/);

    mDisplayDensity = getResources().getDisplayMetrics().density;
    mDefaultAddOn = new DefaultAddOn(context, context);

    mKeyPressTimingHandler = new KeyPressTimingHandler(this);

    mPaint = new Paint();
    mPaint.setAntiAlias(true);
    mPaint.setTextAlign(Align.CENTER);
    mPaint.setAlpha(255);

    mKeyBackgroundPadding = new Rect(0, 0, 0, 0);

    final Resources res = getResources();

    final float slide = res.getDimension(R.dimen.mini_keyboard_slide_allowance);
    mKeyDetector = createKeyDetector(slide);

    mKeyRepeatInterval = 50;

    mNextAlphabetKeyboardName = getResources().getString(R.string.change_lang_regular);
    mNextSymbolsKeyboardName = getResources().getString(R.string.change_symbols_regular);

    final RxSharedPrefs rxSharedPrefs = AnyApplication.prefs(context);

    mDisposables.add(
        rxSharedPrefs
            .getBoolean(
                R.string.settings_key_show_keyboard_name_text_key,
                R.bool.settings_default_show_keyboard_name_text_value)
            .asObservable()
            .subscribe(
                value -> mShowKeyboardNameOnKeyboard = value,
                GenericOnError.onError(
                    "failed to get" + " settings_default_show_keyboard_name_text_value")));
    mDisposables.add(
        rxSharedPrefs
            .getBoolean(
                R.string.settings_key_show_hint_text_key,
                R.bool.settings_default_show_hint_text_value)
            .asObservable()
            .subscribe(
                value -> mShowHintsOnKeyboard = value,
                GenericOnError.onError("failed to get settings_default_show_hint_text_value")));

    mDisposables.add(
        Observable.combineLatest(
                rxSharedPrefs
                    .getBoolean(
                        R.string.settings_key_use_custom_hint_align_key,
                        R.bool.settings_default_use_custom_hint_align_value)
                    .asObservable(),
                rxSharedPrefs
                    .getString(
                        R.string.settings_key_custom_hint_align_key,
                        R.string.settings_default_custom_hint_align_value)
                    .asObservable()
                    .map(Integer::parseInt),
                rxSharedPrefs
                    .getString(
                        R.string.settings_key_custom_hint_valign_key,
                        R.string.settings_default_custom_hint_valign_value)
                    .asObservable()
                    .map(Integer::parseInt),
                (enabled, align, verticalAlign) -> {
                  if (enabled) {
                    return align | verticalAlign;
                  } else {
                    return Gravity.NO_GRAVITY;
                  }
                })
            .subscribe(
                calculatedGravity -> mCustomHintGravity = calculatedGravity,
                GenericOnError.onError("failed to get calculate hint-gravity")));

    mDisposables.add(
        rxSharedPrefs
            .getString(
                R.string.settings_key_swipe_distance_threshold,
                R.string.settings_default_swipe_distance_threshold)
            .asObservable()
            .map(Integer::parseInt)
            .subscribe(
                integer -> {
                  mSwipeXDistanceThreshold = (int) (integer * mDisplayDensity);
                  calculateSwipeDistances();
                },
                GenericOnError.onError("failed to get settings_key_swipe_distance_threshold")));
    mDisposables.add(
        rxSharedPrefs
            .getString(
                R.string.settings_key_swipe_velocity_threshold,
                R.string.settings_default_swipe_velocity_threshold)
            .asObservable()
            .map(Integer::parseInt)
            .subscribe(
                integer -> mSwipeVelocityThreshold = (int) (integer * mDisplayDensity),
                GenericOnError.onError(
                    "failed to get" + " settings_default_swipe_velocity_threshold")));
    mDisposables.add(
        rxSharedPrefs
            .getString(
                R.string.settings_key_theme_case_type_override,
                R.string.settings_default_theme_case_type_override)
            .asObservable()
            .subscribe(
                this::updatePrefSettings,
                GenericOnError.onError("failed to get settings_key_theme_case_type_override")));
    mDisposables.add(
        rxSharedPrefs
            .getBoolean(
                R.string.settings_key_workaround_disable_rtl_fix,
                R.bool.settings_default_workaround_disable_rtl_fix)
            .asObservable()
            .subscribe(
                value -> mAlwaysUseDrawText = value,
                GenericOnError.onError("failed to get settings_key_workaround_disable_rtl_fix")));

    mDisposables.add(
        KeyboardSupport.getKeyboardHeightFactor(context)
            .subscribe(
                factor -> {
                  mKeysHeightFactor = factor;
                  mTextWidthCache.clear();
                  invalidateAllKeys();
                },
                GenericOnError.onError("Failed to getKeyboardHeightFactor")));

    mDisposables.add(
        rxSharedPrefs
            .getString(R.string.settings_key_hint_size, R.string.settings_key_hint_size_default)
            .asObservable()
            .subscribe(
                this::updatePrefSettingsHintTextSizeFactor,
                GenericOnError.onError("failed to get settings_key_hint_size")));

    mDisposables.add(
        AnimationsLevel.createPrefsObservable(context)
            .subscribe(
                mAnimationLevelSubject::onNext, GenericOnError.onError("mAnimationLevelSubject")));

    mDisposables.add(
        rxSharedPrefs
            .getString(
                R.string.settings_key_long_press_timeout,
                R.string.settings_default_long_press_timeout)
            .asObservable()
            .map(Integer::parseInt)
            .subscribe(
                value -> {
                  mSharedPointerTrackersData.longPressKeyTimeout = value;
                  mSharedPointerTrackersData.delayBeforeKeyRepeatStart =
                      Math.max(value, MIRZA_KEY_REPEAT_START_MS);
                },
                GenericOnError.onError("failed to get settings_key_long_press_timeout")));
    mDisposables.add(
        rxSharedPrefs
            .getString(
                R.string.settings_key_long_press_timeout,
                R.string.settings_default_long_press_timeout)
            .asObservable()
            .map(Integer::parseInt)
            .subscribe(
                value -> {
                  mSharedPointerTrackersData.longPressKeyTimeout = value;
                  mSharedPointerTrackersData.delayBeforeKeyRepeatStart =
                      Math.max(value, MIRZA_KEY_REPEAT_START_MS);
                },
                GenericOnError.onError("failed to get settings_key_long_press_timeout")));
    mDisposables.add(
        rxSharedPrefs
            .getString(
                R.string.settings_key_multitap_timeout, R.string.settings_default_multitap_timeout)
            .asObservable()
            .map(Integer::parseInt)
            .subscribe(
                value -> mSharedPointerTrackersData.multiTapKeyTimeout = value,
                GenericOnError.onError("failed to get settings_key_multitap_timeout")));
    mDisposables.add(
        rxSharedPrefs
            .getBoolean(
                R.string.settings_key_touch_trajectory_correction,
                R.bool.settings_default_touch_trajectory_correction)
            .asObservable()
            .subscribe(
                value -> mSharedPointerTrackersData.applyTouchTrajectoryCorrection = value,
                GenericOnError.onError("failed to get settings_key_touch_trajectory_correction")));
  }

  /**
   * The name drawn on the space key. A pad the field chose (phone, number, date) shows none: its English name
   * («phone») only cluttered the key (owner, 27 Nov, a bank amount field beside Samsung's pad).
   */
  @NonNull
  static CharSequence spaceKeyName(@NonNull AnyKeyboard keyboard) {
    switch (keyboard.getKeyboardId()) {
      case "phone_symbols_keyboard":
      case "numbers_symbols_keyboard":
      case "datetime_symbols_keyboard":
      case KeyboardSwitcher.MIRZA_PHONE_SYMBOLS_ID:
      case KeyboardSwitcher.MIRZA_NUMBER_PAGE_ID:
        return "";
      default:
        return keyboard.getKeyboardName();
    }
  }

  /** The name the space key shows now (tests). */
  @NonNull
  public CharSequence getSpaceKeyNameForTests() {
    return mKeyboardName == null ? "" : mKeyboardName;
  }

  /**
   * Owner, 4 Dec 2026 (Samsung's space bar): two small arrows on either side of the language name, so the person sees
   * that a swipe on the space bar changes the language. Drawn in the key's own coordinates, after its label. Each arrow
   * stands a clear gap away from the name and is lighter than it (thin line, half the name's opacity).
   */
  private void mirzaDrawLanguageArrows(
      Canvas canvas, AnyKey key, float labelWidth, float centerY, Paint paint) {
    final float density = getResources().getDisplayMetrics().density;
    final float size = 4f * density;
    final float gap = MIRZA_LANGUAGE_ARROW_GAP_DP * density;
    final float centerX = key.width / 2f;
    // The open side of each arrow faces the name; that side is [gap] away from it, the tip a further [size].
    // Keep both arrows inside the key's bounds on narrow space bars.
    final float minMargin = 4f * density;
    final float left = Math.max(minMargin, centerX - labelWidth / 2f - gap - size);
    final float right = Math.min(key.width - minMargin, centerX + labelWidth / 2f + gap + size);
    final int alpha = paint.getAlpha();
    final Paint.Style style = paint.getStyle();
    final float strokeWidth = paint.getStrokeWidth();
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeWidth(1.25f * density);
    paint.setAlpha(Math.round(alpha * MIRZA_LANGUAGE_ARROW_OPACITY));
    canvas.drawLines(
        new float[] {
          left + size, centerY - size, left, centerY,
          left, centerY, left + size, centerY + size,
          right - size, centerY - size, right, centerY,
          right, centerY, right - size, centerY + size,
        },
        paint);
    paint.setStyle(style);
    paint.setStrokeWidth(strokeWidth);
    paint.setAlpha(alpha);
  }

  /** The space between the language name and each arrow beside it, and the arrows' opacity against the name's. */
  public static final float MIRZA_LANGUAGE_ARROW_GAP_DP = 15f;
  public static final float MIRZA_LANGUAGE_ARROW_OPACITY = 0.5f;

  protected static boolean isSpaceKey(final AnyKey key) {
    return key.getPrimaryCode() == KeyCodes.SPACE;
  }

  public boolean areTouchesDisabled(MotionEvent motionEvent) {
    if (motionEvent != null && mTouchesAreDisabledTillLastFingerIsUp) {
      // calculate new value for mTouchesAreDisabledTillLastFingerIsUp
      // when do we reset the mTouchesAreDisabledTillLastFingerIsUp flag:
      // Only if we have a single pointer
      // and:
      // CANCEL - the single pointer has been cancelled. So no pointers
      // UP - the single pointer has been lifted. So now we have no pointers down.
      // DOWN - this is the first action from the single pointer, so we already were in
      // no-pointers down state.
      final int action = motionEvent.getActionMasked();
      if (motionEvent.getPointerCount() == 1
          && (action == MotionEvent.ACTION_CANCEL
              || action == MotionEvent.ACTION_DOWN
              || action == MotionEvent.ACTION_UP)) {
        mTouchesAreDisabledTillLastFingerIsUp = false;
        // If the action is UP then we will return the previous value (which is TRUE), since
        // the motion events are disabled until AFTER
        // the UP event, so if this event resets the flag, this event should still be
        // disregarded.
        return action == MotionEvent.ACTION_UP;
      }
    }
    return mTouchesAreDisabledTillLastFingerIsUp;
  }

  @Override
  public boolean isAtTwoFingersState() {
    // this is a hack, I know.
    // I know that this is a swipe ONLY after the second finger is up, so I already lost the
    // two-fingers count in the motion event.
    return SystemClock.elapsedRealtime() - mLastTimeHadTwoFingers < TWO_FINGERS_LINGER_TIME;
  }

  @CallSuper
  public void disableTouchesTillFingersAreUp() {
    mKeyPressTimingHandler.cancelAllMessages();
    mKeyPreviewsManager.cancelAllPreviews();

    for (int trackerIndex = 0, trackersCount = mPointerTrackers.size();
        trackerIndex < trackersCount;
        trackerIndex++) {
      PointerTracker tracker = mPointerTrackers.valueAt(trackerIndex);
      sendOnXEvent(MotionEvent.ACTION_CANCEL, 0, 0, 0, tracker);
      tracker.setAlreadyProcessed();
    }

    mTouchesAreDisabledTillLastFingerIsUp = true;
  }

  @Nullable
  protected KeyboardTheme getLastSetKeyboardTheme() {
    return mLastSetTheme;
  }

  @SuppressWarnings("ReferenceEquality")
  @Override
  public void setKeyboardTheme(@NonNull KeyboardTheme theme) {
    if (theme == mLastSetTheme) return;

    clearKeyIconsCache(true);
    mKeysIconBuilders.clear();
    mTextWidthCache.clear();
    mLastSetTheme = theme;
    if (mKeyboard != null) setWillNotDraw(false);

    // the new theme might be of a different size
    requestLayout();
    // Hint to reallocate the buffer if the size changed
    mKeyboardChanged = true;
    invalidateAllKeys();

    final int keyboardThemeStyleResId = getKeyboardStyleResId(theme);

    final int[] remoteKeyboardThemeStyleable =
        theme
            .getResourceMapping()
            .getRemoteStyleableArrayFromLocal(
                com.anysoftkeyboard.api.R.styleable.AnyKeyboardViewTheme);
    final int[] remoteKeyboardIconsThemeStyleable =
        theme
            .getResourceMapping()
            .getRemoteStyleableArrayFromLocal(
                com.anysoftkeyboard.api.R.styleable.AnyKeyboardViewIconsTheme);

    final int[] padding = new int[] {0, 0, 0, 0};

    int keyTypeFunctionAttrId = com.anysoftkeyboard.api.R.attr.key_type_function;
    int keyActionAttrId = com.anysoftkeyboard.api.R.attr.key_type_action;
    int keyActionTypeDoneAttrId = com.anysoftkeyboard.api.R.attr.action_done;
    int keyActionTypeSearchAttrId = com.anysoftkeyboard.api.R.attr.action_search;
    int keyActionTypeGoAttrId = com.anysoftkeyboard.api.R.attr.action_go;

    HashSet<Integer> doneLocalAttributeIds = new HashSet<>();
    TypedArray a =
        theme
            .getPackageContext()
            .obtainStyledAttributes(keyboardThemeStyleResId, remoteKeyboardThemeStyleable);
    final int n = a.getIndexCount();
    for (int i = 0; i < n; i++) {
      final int remoteIndex = a.getIndex(i);
      final int localAttrId =
          theme.getResourceMapping().getLocalAttrId(remoteKeyboardThemeStyleable[remoteIndex]);

      if (setValueFromThemeInternal(a, padding, localAttrId, remoteIndex)) {
        doneLocalAttributeIds.add(localAttrId);
        if (localAttrId == com.anysoftkeyboard.api.R.attr.keyBackground) {
          // keyTypeFunctionAttrId and keyActionAttrId are remote
          final int[] keyStateAttributes =
              theme.getResourceMapping().getRemoteStyleableArrayFromLocal(KEY_TYPES);
          keyTypeFunctionAttrId = keyStateAttributes[0];
          keyActionAttrId = keyStateAttributes[1];
        }
      }
    }
    a.recycle();
    // taking icons
    int iconSetStyleRes = getKeyboardIconsStyleResId(theme);
    if (iconSetStyleRes != 0) {
      a =
          theme
              .getPackageContext()
              .obtainStyledAttributes(iconSetStyleRes, remoteKeyboardIconsThemeStyleable);
      final int iconsCount = a.getIndexCount();
      for (int i = 0; i < iconsCount; i++) {
        final int remoteIndex = a.getIndex(i);
        final int localAttrId =
            theme
                .getResourceMapping()
                .getLocalAttrId(remoteKeyboardIconsThemeStyleable[remoteIndex]);

        if (setKeyIconValueFromTheme(theme, a, localAttrId, remoteIndex)) {
          doneLocalAttributeIds.add(localAttrId);
          if (localAttrId == com.anysoftkeyboard.api.R.attr.iconKeyAction) {
            // keyActionTypeDoneAttrId and keyActionTypeSearchAttrId and
            // keyActionTypeGoAttrId are remote
            final int[] keyStateAttributes =
                theme.getResourceMapping().getRemoteStyleableArrayFromLocal(ACTION_KEY_TYPES);
            keyActionTypeDoneAttrId = keyStateAttributes[0];
            keyActionTypeSearchAttrId = keyStateAttributes[1];
            keyActionTypeGoAttrId = keyStateAttributes[2];
          }
        }
      }
      a.recycle();
    }
    // filling what's missing
    KeyboardTheme fallbackTheme = getKeyboardThemeFactory(getContext()).getFallbackTheme();
    final int keyboardFallbackThemeStyleResId = getKeyboardStyleResId(fallbackTheme);
    a =
        fallbackTheme
            .getPackageContext()
            .obtainStyledAttributes(
                keyboardFallbackThemeStyleResId,
                com.anysoftkeyboard.api.R.styleable.AnyKeyboardViewTheme);

    final int fallbackCount = a.getIndexCount();
    for (int i = 0; i < fallbackCount; i++) {
      final int index = a.getIndex(i);
      final int attrId = com.anysoftkeyboard.api.R.styleable.AnyKeyboardViewTheme[index];
      if (doneLocalAttributeIds.contains(attrId)) {
        continue;
      }
      setValueFromThemeInternal(a, padding, attrId, index);
    }
    a.recycle();
    // taking missing icons
    int fallbackIconSetStyleId = fallbackTheme.getIconsThemeResId();
    a =
        fallbackTheme
            .getPackageContext()
            .obtainStyledAttributes(
                fallbackIconSetStyleId,
                com.anysoftkeyboard.api.R.styleable.AnyKeyboardViewIconsTheme);

    final int fallbackIconsCount = a.getIndexCount();
    for (int i = 0; i < fallbackIconsCount; i++) {
      final int index = a.getIndex(i);
      final int attrId = com.anysoftkeyboard.api.R.styleable.AnyKeyboardViewIconsTheme[index];
      if (doneLocalAttributeIds.contains(attrId)) {
        continue;
      }
      setKeyIconValueFromTheme(fallbackTheme, a, attrId, index);
    }
    a.recycle();
    // creating the key-drawable state provider, as we suppose to have the entire data now
    mDrawableStatesProvider =
        new KeyDrawableStateProvider(
            keyTypeFunctionAttrId,
            keyActionAttrId,
            keyActionTypeDoneAttrId,
            keyActionTypeSearchAttrId,
            keyActionTypeGoAttrId);

    // settings.
    // don't forget that there are THREE padding,
    // the theme's and the
    // background image's padding and the
    // View
    Drawable keyboardBackground = super.getBackground();
    if (keyboardBackground != null) {
      Rect backgroundPadding = new Rect();
      keyboardBackground.getPadding(backgroundPadding);
      padding[0] += backgroundPadding.left;
      padding[1] += backgroundPadding.top;
      padding[2] += backgroundPadding.right;
      padding[3] += backgroundPadding.bottom;
    }
    setPadding(padding[0], padding[1], padding[2], padding[3]);

    final Resources res = getResources();
    final int viewWidth =
        sMirzaBoxWidth > 0
            ? sMirzaBoxWidth
            : (getWidth() > 0) ? getWidth() : res.getDisplayMetrics().widthPixels;
    mKeyboardDimens.setKeyboardMaxWidth(viewWidth - padding[0] - padding[2]);
    mPaint.setTextSize(mKeyTextSize);
  }

  @Override
  @CallSuper
  public void setThemeOverlay(OverlayData overlay) {
    mThemeOverlay = overlay;
    clearKeyIconsCache(true);
    mThemeOverlayCombiner.setOverlayData(overlay);
    final ThemeResourcesHolder themeResources = mThemeOverlayCombiner.getThemeResources();
    setBackground(themeResources.getKeyboardBackground());
    invalidateAllKeys();
  }

  protected KeyDetector createKeyDetector(final float slide) {
    return new MiniKeyboardKeyDetector(slide);
  }

  private boolean setValueFromThemeInternal(
      TypedArray remoteTypedArray, int[] padding, int localAttrId, int remoteTypedArrayIndex) {
    try {
      return setValueFromTheme(remoteTypedArray, padding, localAttrId, remoteTypedArrayIndex);
    } catch (RuntimeException e) {
      Logger.w(
          TAG,
          e,
          "Failed to parse resource with local id  %s, and remote index %d",
          localAttrId,
          remoteTypedArrayIndex);
      if (BuildConfig.DEBUG) throw e;
      return false;
    }
  }

  protected boolean setValueFromTheme(
      TypedArray remoteTypedArray,
      final int[] padding,
      final int localAttrId,
      final int remoteTypedArrayIndex) {
    if (localAttrId == android.R.attr.background) {
      Drawable keyboardBackground = remoteTypedArray.getDrawable(remoteTypedArrayIndex);
      if (keyboardBackground == null) return false;
      mThemeOverlayCombiner.setThemeKeyboardBackground(keyboardBackground);
      setBackground(mThemeOverlayCombiner.getThemeResources().getKeyboardBackground());
    } else if (localAttrId == android.R.attr.paddingLeft) {
      padding[0] = remoteTypedArray.getDimensionPixelSize(remoteTypedArrayIndex, -1);
      if (padding[0] == -1) return false;
    } else if (localAttrId == android.R.attr.paddingTop) {
      padding[1] = remoteTypedArray.getDimensionPixelSize(remoteTypedArrayIndex, -1);
      if (padding[1] == -1) return false;
    } else if (localAttrId == android.R.attr.paddingRight) {
      padding[2] = remoteTypedArray.getDimensionPixelSize(remoteTypedArrayIndex, -1);
      if (padding[2] == -1) return false;
    } else if (localAttrId == android.R.attr.paddingBottom) {
      padding[3] = remoteTypedArray.getDimensionPixelSize(remoteTypedArrayIndex, -1);
      if (padding[3] == -1) return false;
      mKeyboardDimens.setPaddingBottom(padding[3]);
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.keyBackground) {
      Drawable keyBackground = remoteTypedArray.getDrawable(remoteTypedArrayIndex);
      if (keyBackground == null) {
        return false;
      } else {
        mThemeOverlayCombiner.setThemeKeyBackground(keyBackground);
      }
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.verticalCorrection) {
      mOriginalVerticalCorrection =
          remoteTypedArray.getDimensionPixelOffset(remoteTypedArrayIndex, -1);
      if (mOriginalVerticalCorrection == -1) return false;
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.keyTextSize) {
      mKeyTextSize = remoteTypedArray.getDimensionPixelSize(remoteTypedArrayIndex, -1);
      if (mKeyTextSize == -1) return false;
      mKeyTextSize = mKeyTextSize * mKeysHeightFactor * sMirzaKeyTextScale;
      Logger.d(TAG, "AnySoftKeyboardTheme_keyTextSize " + mKeyTextSize);
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.keyTextColor) {
      ColorStateList keyTextColor = remoteTypedArray.getColorStateList(remoteTypedArrayIndex);
      if (keyTextColor == null) {
        keyTextColor =
            new ColorStateList(
                new int[][] {{0}},
                new int[] {remoteTypedArray.getColor(remoteTypedArrayIndex, 0xFF000000)});
      }
      mThemeOverlayCombiner.setThemeTextColor(keyTextColor);
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.labelTextSize) {
      mLabelTextSize = remoteTypedArray.getDimensionPixelSize(remoteTypedArrayIndex, -1);
      if (mLabelTextSize == -1) return false;
      mLabelTextSize *= mKeysHeightFactor * sMirzaKeyTextScale;
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.keyboardNameTextSize) {
      mKeyboardNameTextSize = remoteTypedArray.getDimensionPixelSize(remoteTypedArrayIndex, -1);
      if (mKeyboardNameTextSize == -1) return false;
      mKeyboardNameTextSize *= mKeysHeightFactor;
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.keyboardNameTextColor) {
      mThemeOverlayCombiner.setThemeNameTextColor(
          remoteTypedArray.getColor(remoteTypedArrayIndex, Color.WHITE));
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.shadowColor) {
      mShadowColor = remoteTypedArray.getColor(remoteTypedArrayIndex, 0);
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.shadowRadius) {
      mShadowRadius = remoteTypedArray.getDimensionPixelOffset(remoteTypedArrayIndex, 0);
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.shadowOffsetX) {
      mShadowOffsetX = remoteTypedArray.getDimensionPixelOffset(remoteTypedArrayIndex, 0);
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.shadowOffsetY) {
      mShadowOffsetY = remoteTypedArray.getDimensionPixelOffset(remoteTypedArrayIndex, 0);
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.backgroundDimAmount) {
      mBackgroundDimAmount = remoteTypedArray.getFloat(remoteTypedArrayIndex, -1f);
      if (mBackgroundDimAmount == -1f) return false;
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.keyPreviewBackground) {
      Drawable keyPreviewBackground = remoteTypedArray.getDrawable(remoteTypedArrayIndex);
      if (keyPreviewBackground == null) return false;
      mPreviewPopupTheme.setPreviewKeyBackground(keyPreviewBackground);
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.keyPreviewTextColor) {
      mPreviewPopupTheme.setPreviewKeyTextColor(
          remoteTypedArray.getColor(remoteTypedArrayIndex, 0xFFF));
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.keyPreviewTextSize) {
      int keyPreviewTextSize = remoteTypedArray.getDimensionPixelSize(remoteTypedArrayIndex, -1);
      if (keyPreviewTextSize == -1) return false;
      keyPreviewTextSize = (int) (keyPreviewTextSize * mKeysHeightFactor);
      mPreviewPopupTheme.setPreviewKeyTextSize(keyPreviewTextSize);
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.keyPreviewLabelTextSize) {
      int keyPreviewLabelTextSize =
          remoteTypedArray.getDimensionPixelSize(remoteTypedArrayIndex, -1);
      if (keyPreviewLabelTextSize == -1) return false;
      keyPreviewLabelTextSize = (int) (keyPreviewLabelTextSize * mKeysHeightFactor);
      mPreviewPopupTheme.setPreviewLabelTextSize(keyPreviewLabelTextSize);
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.keyPreviewOffset) {
      mPreviewPopupTheme.setVerticalOffset(
          remoteTypedArray.getDimensionPixelOffset(remoteTypedArrayIndex, 0));
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.previewAnimationType) {
      int previewAnimationType = remoteTypedArray.getInteger(remoteTypedArrayIndex, -1);
      if (previewAnimationType == -1) return false;
      mPreviewPopupTheme.setPreviewAnimationType(previewAnimationType);
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.keyTextStyle) {
      int textStyle = remoteTypedArray.getInt(remoteTypedArrayIndex, 0);
      switch (textStyle) {
        case 0 -> mKeyTextStyle = Typeface.DEFAULT;
        case 1 -> mKeyTextStyle = Typeface.DEFAULT_BOLD;
        case 2 -> mKeyTextStyle = Typeface.defaultFromStyle(Typeface.ITALIC);
        default -> mKeyTextStyle = Typeface.defaultFromStyle(textStyle);
      }
      mPreviewPopupTheme.setKeyStyle(mKeyTextStyle);
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.keyHorizontalGap) {
      float themeHorizontalKeyGap =
          remoteTypedArray.getDimensionPixelOffset(remoteTypedArrayIndex, -1);
      if (themeHorizontalKeyGap == -1) return false;
      mKeyboardDimens.setHorizontalKeyGap(themeHorizontalKeyGap);
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.keyVerticalGap) {
      float themeVerticalRowGap =
          remoteTypedArray.getDimensionPixelOffset(remoteTypedArrayIndex, -1);
      if (themeVerticalRowGap == -1) return false;
      mKeyboardDimens.setVerticalRowGap(themeVerticalRowGap);
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.keyNormalHeight) {
      int themeNormalKeyHeight =
          remoteTypedArray.getDimensionPixelOffset(remoteTypedArrayIndex, -1);
      if (themeNormalKeyHeight == -1) return false;
      mKeyboardDimens.setNormalKeyHeight(themeNormalKeyHeight);
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.keyLargeHeight) {
      int themeLargeKeyHeight = remoteTypedArray.getDimensionPixelOffset(remoteTypedArrayIndex, -1);
      if (themeLargeKeyHeight == -1) return false;
      mKeyboardDimens.setLargeKeyHeight(themeLargeKeyHeight);
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.keySmallHeight) {
      int themeSmallKeyHeight = remoteTypedArray.getDimensionPixelOffset(remoteTypedArrayIndex, -1);
      if (themeSmallKeyHeight == -1) return false;
      mKeyboardDimens.setSmallKeyHeight(themeSmallKeyHeight);
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.hintTextSize) {
      mHintTextSize = remoteTypedArray.getDimensionPixelSize(remoteTypedArrayIndex, -1);
      if (mHintTextSize == -1) return false;
      mHintTextSize *= mKeysHeightFactor;
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.hintTextColor) {
      mThemeOverlayCombiner.setThemeHintTextColor(
          remoteTypedArray.getColor(remoteTypedArrayIndex, 0xFF000000));
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.hintLabelVAlign) {
      mThemeHintLabelVAlign = remoteTypedArray.getInt(remoteTypedArrayIndex, Gravity.BOTTOM);
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.hintLabelAlign) {
      mThemeHintLabelAlign = remoteTypedArray.getInt(remoteTypedArrayIndex, Gravity.RIGHT);
    } else if (localAttrId == com.anysoftkeyboard.api.R.attr.keyTextCaseStyle) {
      mTextCaseType = remoteTypedArray.getInt(remoteTypedArrayIndex, 0);
    }
    return true;
  }

  private boolean setKeyIconValueFromTheme(
      KeyboardTheme theme,
      TypedArray remoteTypeArray,
      final int localAttrId,
      final int remoteTypedArrayIndex) {
    final int keyCode = ThemeAttributeKeyCodes.getKeyCodeForIconThemeAttribute(localAttrId);
    if (keyCode == 0) {
      if (BuildConfig.DEBUG) {
        throw new IllegalArgumentException(
            "No valid keycode for attr " + remoteTypeArray.getResourceId(remoteTypedArrayIndex, 0));
      }
      Logger.w(
          TAG,
          "No valid keycode for attr %d",
          remoteTypeArray.getResourceId(remoteTypedArrayIndex, 0));
      return false;
    } else {
      mKeysIconBuilders.put(
          keyCode, DrawableBuilder.build(theme, remoteTypeArray, remoteTypedArrayIndex));
      Logger.d(
          TAG,
          "DrawableBuilders size is %d, newest key code %d for resId %d (at index %d)",
          mKeysIconBuilders.size(),
          keyCode,
          remoteTypeArray.getResourceId(remoteTypedArrayIndex, 0),
          remoteTypedArrayIndex);
      return true;
    }
  }

  protected int getKeyboardStyleResId(KeyboardTheme theme) {
    return theme.getPopupThemeResId();
  }

  protected int getKeyboardIconsStyleResId(KeyboardTheme theme) {
    return theme.getPopupIconsThemeResId();
  }

  /**
   * Returns the {@link OnKeyboardActionListener} object.
   *
   * @return the listener attached to this keyboard
   */
  protected OnKeyboardActionListener getOnKeyboardActionListener() {
    return mKeyboardActionListener;
  }

  @Override
  public void setOnKeyboardActionListener(OnKeyboardActionListener listener) {
    mKeyboardActionListener = listener;
    for (int trackerIndex = 0, trackersCount = mPointerTrackers.size();
        trackerIndex < trackersCount;
        trackerIndex++) {
      PointerTracker tracker = mPointerTrackers.valueAt(trackerIndex);
      tracker.setOnKeyboardActionListener(listener);
    }
  }

  protected void setKeyboard(@NonNull AnyKeyboard keyboard, float verticalCorrection) {
    if (mKeyboard != null) {
      dismissAllKeyPreviews();
    }
    if (mLastSetTheme != null) setWillNotDraw(false);

    // Remove any pending messages, except dismissing preview
    mKeyPressTimingHandler.cancelAllMessages();
    mKeyPreviewsManager.cancelAllPreviews();
    // Mirza (owner, 29 Dec 2026: «گاهی انگار دکمه‌ی گ فشرده شده»): a page that leaves under a held finger is kept in the
    // cache with that key still pressed, and the lift goes to the new page; the letters came back with the key lit.
    // Not on the same keyboard: a held Shift stays pressed.
    if (keyboard != mKeyboard) {
      if (mKeyboard != null) releaseLitKeys(mKeyboard);
      if (releaseLitKeys(keyboard)) litKey("opened");
    }
    mKeyboard = keyboard;
    if (!(keyboard instanceof com.anysoftkeyboard.keyboards.AnyPopupKeyboard)) com.anysoftkeyboard.mirza.MirzaDiag.layout(keyboard.getKeyboardName(), keyboard.isAlphabetKeyboard());
    mKeyboardName = spaceKeyName(keyboard);
    mKeys = mKeyDetector.setKeyboard(keyboard, keyboard.getShiftKey());
    mKeyDetector.setCorrection(-getPaddingLeft(), -getPaddingTop() + verticalCorrection);
    for (int trackerIndex = 0, trackersCount = mPointerTrackers.size();
        trackerIndex < trackersCount;
        trackerIndex++) {
      PointerTracker tracker = mPointerTrackers.valueAt(trackerIndex);
      tracker.setKeyboard(mKeys);
    }
    // setting the icon/text
    setSpecialKeysIconsAndLabels();

    // the new keyboard might be of a different size
    requestLayout();

    // Hint to reallocate the buffer if the size changed
    mKeyboardChanged = true;
    invalidateAllKeys();
    computeProximityThreshold(keyboard);
    calculateSwipeDistances();
  }

  private void clearKeyIconsCache(boolean withOverlay) {
    for (int i = 0; i < mKeysIcons.size(); i++) {
      Drawable d = mKeysIcons.valueAt(i);
      if (withOverlay) mThemeOverlayCombiner.clearFromIcon(d);
      CompatUtils.unbindDrawable(d);
    }
    mKeysIcons.clear();
  }

  private void calculateSwipeDistances() {
    final AnyKeyboard kbd = getKeyboard();
    if (kbd == null) {
      mSwipeYDistanceThreshold = 0;
    } else {
      mSwipeYDistanceThreshold =
          (int)
              (mSwipeXDistanceThreshold
                  * (((float) kbd.getHeight()) / ((float) kbd.getMinWidth())));
    }
    mSwipeSpaceXDistanceThreshold = mSwipeXDistanceThreshold / 2;
    mSwipeYDistanceThreshold = mSwipeYDistanceThreshold / 2;
  }

  /**
   * Returns the current keyboard being displayed by this view.
   *
   * @return the currently attached keyboard
   */
  public AnyKeyboard getKeyboard() {
    return mKeyboard;
  }

  @Override
  public final void setKeyboard(
      AnyKeyboard currentKeyboard,
      CharSequence nextAlphabetKeyboard,
      CharSequence nextSymbolsKeyboard) {
    mNextAlphabetKeyboardName = nextAlphabetKeyboard;
    if (TextUtils.isEmpty(mNextAlphabetKeyboardName)) {
      mNextAlphabetKeyboardName = getResources().getString(R.string.change_lang_regular);
    }
    mNextSymbolsKeyboardName = nextSymbolsKeyboard;
    if (TextUtils.isEmpty(mNextSymbolsKeyboardName)) {
      mNextSymbolsKeyboardName = getResources().getString(R.string.change_symbols_regular);
    }
    setKeyboard(currentKeyboard, mOriginalVerticalCorrection);
  }

  @Override
  public boolean setShifted(boolean shifted) {
    if (mKeyboard != null && mKeyboard.setShifted(shifted)) {
      if (!(mKeyboard instanceof com.anysoftkeyboard.keyboards.AnyPopupKeyboard)) com.anysoftkeyboard.mirza.MirzaDiag.shift(shifted ? com.anysoftkeyboard.mirza.MirzaDiag.SHIFT_ON : com.anysoftkeyboard.mirza.MirzaDiag.SHIFT_OFF);
      // The whole keyboard probably needs to be redrawn
      invalidateAllKeys();
      return true;
    }
    return false;
  }

  @Override
  public boolean setShiftLocked(boolean shiftLocked) {
    AnyKeyboard keyboard = getKeyboard();
    if (keyboard != null && keyboard.setShiftLocked(shiftLocked)) {
      if (shiftLocked && !(keyboard instanceof com.anysoftkeyboard.keyboards.AnyPopupKeyboard)) com.anysoftkeyboard.mirza.MirzaDiag.shift(com.anysoftkeyboard.mirza.MirzaDiag.SHIFT_LOCK);
      invalidateAllKeys();
      return true;
    }
    return false;
  }

  /**
   * Returns the state of the shift key of the UI, if any.
   *
   * @return true if the shift is in a pressed state, false otherwise. If there is no shift key on
   *     the keyboard or there is no keyboard attached, it returns false.
   */
  @Override
  public boolean isShifted() {
    // if there no keyboard is set, then the shift state is false
    return mKeyboard != null && mKeyboard.isShifted();
  }

  @Override
  public boolean setControl(boolean control) {
    if (mKeyboard != null && mKeyboard.setControl(control)) {
      // The whole keyboard probably needs to be redrawn
      invalidateAllKeys();
      return true;
    }
    return false;
  }

  /**
   * When enabled, calls to {@link OnKeyboardActionListener#onKey} will include key mCodes for
   * adjacent keys. When disabled, only the primary key code will be reported.
   *
   * @param enabled whether or not the proximity correction is enabled
   */
  public void setProximityCorrectionEnabled(boolean enabled) {
    mKeyDetector.setProximityCorrectionEnabled(enabled);
  }

  private boolean isShiftedAccordingToCaseType(boolean keyShiftState) {
    switch (mTextCaseForceOverrideType) {
      case -1 -> {
        return switch (mTextCaseType) {
          case 0 -> keyShiftState; // auto
          case 1 -> false; // lowercase always
          case 2 -> true; // uppercase always
          default -> keyShiftState;
        };
      }
      case 1 -> {
        return false; // lowercase always
      }
      case 2 -> {
        return true; // uppercase always
      }
      default -> {
        return keyShiftState;
      }
    }
  }

  @VisibleForTesting
  CharSequence adjustLabelToShiftState(AnyKey key) {
    CharSequence label = key.label;
    if (isShiftedAccordingToCaseType(mKeyboard.isShifted())) {
      if (!TextUtils.isEmpty(key.shiftedKeyLabel)) {
        return key.shiftedKeyLabel;
      } else if (key.shiftedText != null) {
        label = key.shiftedText;
      } else if (label != null && label.length() == 1) {
        label =
            Character.toString(
                (char)
                    key.getCodeAtIndex(
                        0, isShiftedAccordingToCaseType(mKeyDetector.isKeyShifted(key))));
      }
      // remembering for next time
      if (key.isShiftCodesAlways()) key.shiftedKeyLabel = label;
    }
    return label;
  }

  @Override
  public void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
    // Round up a little
    if (mKeyboard == null) {
      super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    } else {
      int width = mKeyboard.getMinWidth() + getPaddingLeft() + getPaddingRight();
      if (MeasureSpec.getSize(widthMeasureSpec) < width + 10) {
        width = MeasureSpec.getSize(widthMeasureSpec);
      }
      int height = mKeyboard.getHeight() + getPaddingTop() + getPaddingBottom();
      setMeasuredDimension(width, height);
    }
  }

  /**
   * Compute the average distance between adjacent keys (horizontally and vertically) and square it
   * to get the proximity threshold. We use a square here and in computing the touch distance from a
   * key's center to avoid taking a square root.
   */
  private void computeProximityThreshold(Keyboard keyboard) {
    if (keyboard == null) {
      return;
    }
    final Keyboard.Key[] keys = mKeys;
    if (keys == null) {
      return;
    }
    int length = keys.length;
    int dimensionSum = 0;
    for (Keyboard.Key key : keys) {
      dimensionSum += Math.min(key.width, key.height) + key.gap;
    }
    if (dimensionSum < 0 || length == 0) {
      return;
    }
    mKeyDetector.setProximityThreshold((int) (dimensionSum * 1.4f / length));
  }

  @Override
  @CallSuper
  public void onDraw(@NonNull final Canvas viewCanvas) {
    super.onDraw(viewCanvas);
    Canvas canvas = viewCanvas;
    if (mKeyboardChanged
        || mMirzaLastDrawnKeyBorders != sMirzaShowKeyBorders
        || mMirzaLastDrawnSoftIcons != sMirzaSoftIcons
        || mMirzaLastDrawnSpaceLanguageArrows != sMirzaShowSpaceLanguageArrows) {
      mMirzaLastDrawnSoftIcons = sMirzaSoftIcons;
      mMirzaLastDrawnKeyBorders = sMirzaShowKeyBorders;
      mMirzaLastDrawnSpaceLanguageArrows = sMirzaShowSpaceLanguageArrows;
      invalidateAllKeys();
      mKeyboardChanged = false;
    }

    canvas.getClipBounds(mDirtyRect);

    if (mKeyboard == null) {
      return;
    }

    final Paint paint = mPaint;
    final boolean drawKeyboardNameText =
        mShowKeyboardNameOnKeyboard && (mKeyboardNameTextSize > 1f);

    final boolean drawHintText = (mHintTextSize > 1) && mShowHintsOnKeyboard;

    final ThemeResourcesHolder themeResourcesHolder = mThemeOverlayCombiner.getThemeResources();
    final ColorStateList keyTextColor = themeResourcesHolder.getKeyTextColor();

    // allow preferences to override theme settings for hint text position
    final int hintAlign =
        mCustomHintGravity == Gravity.NO_GRAVITY
            ? mThemeHintLabelAlign
            : mCustomHintGravity & Gravity.HORIZONTAL_GRAVITY_MASK;
    final int hintVAlign =
        mCustomHintGravity == Gravity.NO_GRAVITY
            ? mThemeHintLabelVAlign
            : mCustomHintGravity & Gravity.VERTICAL_GRAVITY_MASK;

    final Drawable keyBackground = themeResourcesHolder.getKeyBackground();
    final boolean mirzaPad = KeyboardSwitcher.isMirzaPad(mKeyboard);
    final Rect clipRegion = mClipRegion;
    final int kbdPaddingLeft = getPaddingLeft();
    final int kbdPaddingTop = getPaddingTop();
    final Keyboard.Key[] keys = mKeys;
    final Keyboard.Key invalidKey = mInvalidatedKey;

    final boolean useNodes =
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q
            && viewCanvas.isHardwareAccelerated();
    if (useNodes
        && (mKeyNodesFor != keys
            || mKeyNodes == null
            || mKeyNodesWidth != getWidth()
            || mKeyNodesHeight != getHeight())) {
      mKeyNodesWidth = getWidth();
      mKeyNodesHeight = getHeight();
      mKeyNodes = new RenderNode[keys.length];
      mKeyNodeDirty = new boolean[keys.length];
      mKeyNodesFor = keys;
      mKeyNodesAllDirty = true;
    }
    final boolean allNodesDirty = mKeyNodesAllDirty;
    mKeyNodesAllDirty = false;
    int keyIndex = -1;

    boolean drawSingleKey = false;
    // TODO we should use Rect.inset and Rect.contains here.
    // Is clipRegion completely contained within the invalidated key?
    if (invalidKey != null
        && canvas.getClipBounds(clipRegion)
        && invalidKey.x + kbdPaddingLeft - 1 <= clipRegion.left
        && invalidKey.y + kbdPaddingTop - 1 <= clipRegion.top
        && Keyboard.Key.getEndX(invalidKey) + kbdPaddingLeft + 1 >= clipRegion.right
        && Keyboard.Key.getEndY(invalidKey) + kbdPaddingTop + 1 >= clipRegion.bottom) {
      drawSingleKey = true;
    }

    for (Keyboard.Key keyBase : keys) {
      keyIndex++;
      final AnyKey key = (AnyKey) keyBase;
      final boolean keyIsSpace = isSpaceKey(key);
      RenderNode node = null;
      if (useNodes) {
        node = mKeyNodes[keyIndex];
        if (node == null) {
          node = new RenderNode("mirza-key");
          mKeyNodes[keyIndex] = node;
        }
        final boolean changed = allNodesDirty || mKeyNodeDirty[keyIndex] || !node.hasDisplayList();
        mKeyNodeDirty[keyIndex] = false;
        if (!changed) {
          viewCanvas.drawRenderNode(node);
          continue;
        }
        node.setPosition(0, 0, getWidth(), getHeight());
        canvas = node.beginRecording();
      } else if (drawSingleKey && (invalidKey != key)) {
        continue;
      }
      try {
      if (!useNodes && !mDirtyRect.intersects(
          key.x + kbdPaddingLeft,
          key.y + kbdPaddingTop,
          Keyboard.Key.getEndX(key) + kbdPaddingLeft,
          Keyboard.Key.getEndY(key) + kbdPaddingTop)) {
        continue;
      }
      int[] drawableState = key.getCurrentDrawableState(mDrawableStatesProvider);

      if (keyIsSpace) {
        paint.setColor(themeResourcesHolder.getNameTextColor());
      } else {
        paint.setColor(keyTextColor.getColorForState(drawableState, 0xFF000000));
      }
      keyBackground.setState(drawableState);

      // Switch the character to uppercase if shift is pressed
      CharSequence label = key.label == null ? null : adjustLabelToShiftState(key);

      final Rect bounds = keyBackground.getBounds();
      if ((key.width != bounds.right) || (key.height != bounds.bottom) || bounds.left != 0) {
        keyBackground.setBounds(0, 0, key.width, key.height);
      }
      canvas.translate(key.x + kbdPaddingLeft, key.y + kbdPaddingTop);
      if (mirzaPad) {
        mirzaDrawPadKey(canvas, key, paint, drawableState, paint.getColor());
        canvas.translate(-key.x - kbdPaddingLeft, -key.y - kbdPaddingTop);
        continue;
      }
      final int drawCode = key.getPrimaryCode();
      if (sMirzaShowKeyBorders
          || key.pressed
          || drawCode == KeyCodes.SPACE
          || drawCode == KeyCodes.ENTER) {
        keyBackground.draw(canvas);
      }

      if (TextUtils.isEmpty(label)) {
        Drawable iconToDraw = getIconToDrawForKey(key, false);
        if (iconToDraw != null /* && shouldDrawIcon */) {
          // http://developer.android.com/reference/android/graphics/drawable/Drawable.html#getCurrent()
          // http://stackoverflow.com/a/103600/1324235
          final boolean is9Patch = iconToDraw.getCurrent() instanceof NinePatchDrawable;

          // Special handing for the upper-right number hint icons
          final int drawableWidth;
          final int drawableHeight;
          final int drawableX;
          final int drawableY;

          drawableWidth = is9Patch ? key.width : iconToDraw.getIntrinsicWidth();
          drawableHeight = is9Patch ? key.height : iconToDraw.getIntrinsicHeight();
          drawableX =
              (key.width + mKeyBackgroundPadding.left - mKeyBackgroundPadding.right - drawableWidth)
                  / 2;
          drawableY =
              (key.height
                      + mKeyBackgroundPadding.top
                      - mKeyBackgroundPadding.bottom
                      - drawableHeight)
                  / 2;

          final CharSequence langCaption = mirzaLangCaption(key, paint.getColor());
          if (langCaption != null) {
            mirzaDrawLangKey(canvas, key, iconToDraw, langCaption, paint);
          } else {
          canvas.translate(drawableX, drawableY);
          iconToDraw.setBounds(0, 0, drawableWidth, drawableHeight);
          com.anysoftkeyboard.mirza.MirzaKeyIcon.tint(key, iconToDraw, paint.getColor());
          iconToDraw.draw(canvas);
          canvas.translate(-drawableX, -drawableY);
          }
          if (keyIsSpace && drawKeyboardNameText) {
            // now a little hack, I'll set the label now, so it get
            // drawn.
            label = mKeyboardName;
          }
        } else {
          // ho... no icon.
          // I'll try to guess the text
          label = guessLabelForKey(key.getPrimaryCode());
        }
      }

      if (label != null && com.anysoftkeyboard.keyboards.AnyPopupKeyboard.mirzaIsMarkLabel(label)) {
        // a vowel mark of a popup: a short line and the mark just on it, both centred (owner, 5 Dec)
        mirzaDrawMarkLabel(
            canvas,
            paint,
            label.charAt(1),
            mKeyBackgroundPadding.left,
            mKeyBackgroundPadding.top,
            key.width - mKeyBackgroundPadding.left - mKeyBackgroundPadding.right,
            key.height - mKeyBackgroundPadding.top - mKeyBackgroundPadding.bottom);
      } else if (label != null) {
        // For characters, use large font. For labels like "Done", use
        // small font.
        final FontMetrics fm;
        if (keyIsSpace) {
          paint.setTextSize(mKeyboardNameTextSize);
          paint.setTypeface(mCustomRegularTypeface != null ? mCustomRegularTypeface : Typeface.DEFAULT_BOLD);
          if (mKeyboardNameFontMetrics == null) {
            mKeyboardNameFontMetrics = paint.getFontMetrics();
          }
          fm = mKeyboardNameFontMetrics;
        } else if (label.length() > 1 && key.getCodesCount() < 2
            && !com.anysoftkeyboard.keyboards.AnyPopupKeyboard.mirzaIsMarkLabel(label)) {
          setPaintForLabelText(paint);
          if (mLabelFontMetrics == null) mLabelFontMetrics = paint.getFontMetrics();
          fm = mLabelFontMetrics;
        } else {
          setPaintToKeyText(paint);
          if (mTextFontMetrics == null) mTextFontMetrics = paint.getFontMetrics();
          fm = mTextFontMetrics;
        }

        if (EmojiUtils.isLabelOfEmoji(label)) {
          paint.setTextSize(2f * paint.getTextSize());
        }

        final float labelHeight = -fm.top;
        // Draw a drop shadow for the text
        paint.setShadowLayer(mShadowRadius, mShadowOffsetX, mShadowOffsetY, mShadowColor);

        final float textWidth = adjustTextSizeForLabel(paint, label, key.width);

        // the center of the drawable space, which is value used
        // previously for vertically
        // positioning the key label
        final float centerY =
            mKeyBackgroundPadding.top
                + ((float) (key.height - mKeyBackgroundPadding.top - mKeyBackgroundPadding.bottom)
                    / 2); // Mirza (owner, 22 Nov): the language name sits in the middle of the space bar

        // the X coordinate for the center of the main label text is
        // unaffected by the hints
        final float textX =
            mKeyBackgroundPadding.left
                + (key.width - mKeyBackgroundPadding.left - mKeyBackgroundPadding.right) / 2f;
        final float textY;
        // Some devices (mostly pre-Honeycomb, have issues with RTL text
        // drawing.
        // Of course, there is no issue with a single character :)
        // so, we'll use the RTL secured drawing (via StaticLayout) for
        // labels.
        if (label.length() > 1 && !mAlwaysUseDrawText
            && !com.anysoftkeyboard.keyboards.AnyPopupKeyboard.mirzaIsMarkLabel(label)) {
          // calculate Y coordinate of top of text based on center
          // location
          textY = centerY - ((labelHeight - paint.descent()) / 2);
          canvas.translate(textX, textY);
          // RTL fix. But it costs, let do it when in need (more than
          // 1 character)
          StaticLayout labelText =
              new StaticLayout(
                  label,
                  new TextPaint(paint),
                  (int) textWidth,
                  Alignment.ALIGN_NORMAL,
                  1.0f,
                  0.0f,
                  false);
          labelText.draw(canvas);
        } else {
          // to get Y coordinate of baseline from center of text,
          // first add half the height (to get to
          // bottom of text), then subtract the part below the
          // baseline. Note that fm.top is negative.
          textY = centerY + ((labelHeight - paint.descent()) / 2);
          canvas.translate(textX, textY);
          canvas.drawText(label, 0, label.length(), 0, 0, paint);
        }
        canvas.translate(-textX, -textY);
        // (-)
        if (keyIsSpace && sMirzaShowSpaceLanguageArrows) {
          mirzaDrawLanguageArrows(canvas, key, textWidth, centerY, paint);
        }

        // Turn off drop shadow
        paint.setShadowLayer(0, 0, 0, 0);
      }

      if (drawHintText
          && (mHintTextSizeMultiplier > 0)
          && ((key.popupCharacters != null && key.popupCharacters.length() > 0)
              || (key.popupResId != 0)
              || (key.longPressCode != 0))) {
        Align oldAlign = paint.getTextAlign();

        String hintText = "";

        if (key.hintLabel != null && key.hintLabel.length() > 0) {
          hintText = key.hintLabel.toString();
          // it is the responsibility of the keyboard layout
          // designer to ensure that they do
          // not put too many characters in the hint label...
        } else if (key.longPressCode != 0) {
          if (Character.isLetterOrDigit(key.longPressCode)) {
            hintText = new String(new int[] {key.longPressCode}, 0, 1);
          }
        } else if (key.popupCharacters != null && !MIRZA_ONLY_LAYOUT_HINTS) {
          final String hintString = key.popupCharacters.toString();
          final int hintLength = Character.codePointCount(hintString, 0, hintString.length());
          if (hintLength <= 3) {
            hintText = hintString;
          } else {
            hintText = hintString.substring(0, Character.offsetByCodePoints(hintString, 0, 3));
          }
        }

        if (mKeyboard.isShifted()) {
          hintText = hintText.toUpperCase(getKeyboard().getLocale());
        }

        // now draw hint
        paint.setTypeface(mCustomRegularTypeface != null ? mCustomRegularTypeface : Typeface.DEFAULT);
        paint.setColor(themeResourcesHolder.getHintTextColor());
        paint.setTextSize(mHintTextSize * mHintTextSizeMultiplier);
        // get the hint text font metrics so that we know the size
        // of the hint when
        // we try to position the main label (to try to make sure
        // they don't overlap)
        if (mHintTextFontMetrics == null) {
          mHintTextFontMetrics = paint.getFontMetrics();
        }

        // Mirza (owner, 5 Dec): the corner letter keeps a clear inset from the key's edges, 3dp
        final float hintInset = 3f * getResources().getDisplayMetrics().density;
        final float hintX;
        final float hintY;

        // the (float) 0.5 value is added or subtracted to just give
        // a little more room
        // in case the theme designer didn't account for the hint
        // label location
        if (hintAlign == Gravity.START || hintAlign == Gravity.LEFT) { // the theme sends LEFT (3), never START
          paint.setTextAlign(Align.LEFT);
          hintX = mKeyBackgroundPadding.left + 0.5f + hintInset;
        } else if (hintAlign == Gravity.CENTER_HORIZONTAL) {
          // center
          paint.setTextAlign(Align.CENTER);
          hintX =
              mKeyBackgroundPadding.left
                  + (float) (key.width - mKeyBackgroundPadding.left - mKeyBackgroundPadding.right)
                      / 2;
        } else {
          // right
          paint.setTextAlign(Align.RIGHT);
          hintX = key.width - mKeyBackgroundPadding.right - 0.5f - hintInset;
        }

        if (hintVAlign == Gravity.TOP) {
          // above
          hintY = mKeyBackgroundPadding.top - mHintTextFontMetrics.top + 0.5f + hintInset;
        } else {
          // below
          hintY = key.height - mKeyBackgroundPadding.bottom - mHintTextFontMetrics.bottom - 0.5f - hintInset;
        }

        canvas.drawText(hintText, hintX, hintY, paint);
        paint.setTextAlign(oldAlign);
      }

      canvas.translate(-key.x - kbdPaddingLeft, -key.y - kbdPaddingTop);
      } finally {
        if (node != null) {
          node.endRecording();
          viewCanvas.drawRenderNode(node);
        }
      }
    }
    mInvalidatedKey = null;

    mDirtyRect.setEmpty();
  }

  /**
   * Mirza (owner, 22 Nov: keys like Samsung's): a key shows only the one alternate letter its layout names
   * (hintLabel), never a list of its long-press characters.
   */
  private static final boolean MIRZA_ONLY_LAYOUT_HINTS = true;

  private float adjustTextSizeForLabel(
      final Paint paint, final CharSequence label, final int width) {
    TextWidthCacheKey cacheKey = new TextWidthCacheKey(label, width);
    if (mTextWidthCache.containsKey(cacheKey)) {
      return mTextWidthCache.get(cacheKey).setCachedValues(paint);
    }
    float textSize = paint.getTextSize();
    float textWidth = paint.measureText(label, 0, label.length());
    // I'm going to try something if the key is too small for the
    // text:
    // 1) divide the text size by 1.5
    // 2) if still too large, divide by 2.5
    // 3) show no text
    if (textWidth > width) {
      textSize = mKeyTextSize / 1.5f;
      paint.setTextSize(textSize);
      textWidth = paint.measureText(label, 0, label.length());
      if (textWidth > width) {
        textSize = mKeyTextSize / 2.5f;
        paint.setTextSize(textSize);
        textWidth = paint.measureText(label, 0, label.length());
        if (textWidth > width) {
          textSize = 0f;
          paint.setTextSize(textSize);
          textWidth = paint.measureText(label, 0, label.length());
        }
      }
    }

    mTextWidthCache.put(cacheKey, new TextWidthCacheValue(textSize, textWidth));
    return textWidth;
  }

  @Nullable private Typeface mCustomRegularTypeface;
  @Nullable private Typeface mCustomBoldTypeface;

  public void setCustomTypeface(@Nullable Typeface regular, @Nullable Typeface bold) {
    mCustomRegularTypeface = regular;
    mCustomBoldTypeface = bold;
    mTextWidthCache.clear();
    mKeyboardNameFontMetrics = null;
    mLabelFontMetrics = null;
    mHintTextFontMetrics = null;
    mTextFontMetrics = null;
    invalidateAllKeys();
  }

  protected void setPaintForLabelText(Paint paint) {
    paint.setTextSize(mLabelTextSize);
    paint.setTypeface(mCustomBoldTypeface != null ? mCustomBoldTypeface : Typeface.DEFAULT_BOLD);
  }

  private static final Rect MIRZA_MARK_INK = new Rect();
  private static final float[] MIRZA_MARK_GEOMETRY = new float[5];
  private static final RectF MIRZA_MARK_LINE = new RectF();

  /**
   * Lays out a vowel mark of a popup in a [w] x [h] key (owner, 5 Dec): a short slim line (about 34 % of the key's
   * width), and the bare mark centred just above it (or just under it for kasra and kasratan), sized proportionally to
   * the neighboring punctuation keys (about 14 % of key height and capped at 32 % of key width so flat marks like fatha
   * do not blow up into thick slabs). Sets [paint]'s size and writes {glyphX, glyphBaseline, lineTop, lineThickness}.
   */
  private static void mirzaMarkGeometry(Paint paint, char mark, float w, float h) {
    final String text = "\u00A0" + mark;
    paint.setTextAlign(Paint.Align.LEFT);
    paint.setTextSize(100f);
    paint.getTextBounds(text, 0, text.length(), MIRZA_MARK_INK);
    float size = 100f * 0.145f * h / Math.max(1, MIRZA_MARK_INK.height());
    paint.setTextSize(size);
    paint.getTextBounds(text, 0, text.length(), MIRZA_MARK_INK);
    if (MIRZA_MARK_INK.width() > 0.32f * w) {
      size *= 0.32f * w / MIRZA_MARK_INK.width();
      paint.setTextSize(size);
      paint.getTextBounds(text, 0, text.length(), MIRZA_MARK_INK);
    }
    final float thickness = Math.max(2f, 0.032f * h);
    final float gap = 0.04f * h;
    final float markHeight = MIRZA_MARK_INK.height();
    final float top = (h - (markHeight + gap + thickness)) / 2f;
    final boolean below = com.anysoftkeyboard.keyboards.AnyPopupKeyboard.mirzaMarkIsBelow(mark);
    final float inkTop = below ? top + thickness + gap : top;
    MIRZA_MARK_GEOMETRY[0] = w / 2f - (MIRZA_MARK_INK.left + MIRZA_MARK_INK.right) / 2f;
    MIRZA_MARK_GEOMETRY[1] = inkTop - MIRZA_MARK_INK.top;
    MIRZA_MARK_GEOMETRY[2] = below ? top : top + markHeight + gap;
    MIRZA_MARK_GEOMETRY[3] = thickness;
  }

  /** The line of a vowel-mark label, in the key's own coordinates (public for the tests). */
  public static void mirzaDrawMarkLine(Canvas canvas, Paint paint, char mark, float w, float h) {
    mirzaMarkGeometry(paint, mark, w, h);
    final float length = 0.34f * w;
    MIRZA_MARK_LINE.set(
        (w - length) / 2f,
        MIRZA_MARK_GEOMETRY[2],
        (w + length) / 2f,
        MIRZA_MARK_GEOMETRY[2] + MIRZA_MARK_GEOMETRY[3]);
    canvas.drawRoundRect(MIRZA_MARK_LINE, MIRZA_MARK_GEOMETRY[3] / 2f, MIRZA_MARK_GEOMETRY[3] / 2f, paint);
  }

  /** The bare mark of a vowel-mark label, in the key's own coordinates (public for the tests). */
  public static void mirzaDrawMarkGlyph(Canvas canvas, Paint paint, char mark, float w, float h) {
    mirzaMarkGeometry(paint, mark, w, h);
    canvas.drawText("\u00A0" + mark, MIRZA_MARK_GEOMETRY[0], MIRZA_MARK_GEOMETRY[1], paint);
  }

  private void mirzaDrawMarkLabel(Canvas canvas, Paint paint, char mark, float left, float top, float w, float h) {
    setPaintToKeyText(paint);
    final Paint.Align align = paint.getTextAlign();
    paint.setShadowLayer(0, 0, 0, 0);
    canvas.save();
    canvas.translate(left, top);
    mirzaDrawMarkLine(canvas, paint, mark, w, h);
    mirzaDrawMarkGlyph(canvas, paint, mark, w, h);
    canvas.restore();
    paint.setTextAlign(align);
  }

  public void setPaintToKeyText(final Paint paint) {
    paint.setTextSize(mKeyTextSize);
    paint.setTypeface(mCustomRegularTypeface != null ? mCustomRegularTypeface : mKeyTextStyle);
  }

  @Override
  public void setKeyboardActionType(final int imeOptions) {
    if ((imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0) {
      // IME_FLAG_NO_ENTER_ACTION:
      // Flag of imeOptions: used in conjunction with one of the actions masked by
      // IME_MASK_ACTION.
      // If this flag is not set, IMEs will normally replace the "enter" key with the action
      // supplied.
      // This flag indicates that the action should not be available in-line as a replacement
      // for the "enter" key.
      // Typically this is because the action has such a significant impact or is not
      // recoverable enough
      // that accidentally hitting it should be avoided, such as sending a message.
      // Note that TextView will automatically set this flag for you on multi-line text views.
      mKeyboardActionType = EditorInfo.IME_ACTION_NONE;
    } else {
      mKeyboardActionType = (imeOptions & EditorInfo.IME_MASK_ACTION);
    }

    // setting the icon/text
    setSpecialKeysIconsAndLabels();
  }

  private void setSpecialKeysIconsAndLabels() {
    Keyboard.Key enterKey = findKeyByPrimaryKeyCode(KeyCodes.ENTER);
    if (enterKey != null) {
      enterKey.icon = null;
      enterKey.iconPreview = null;
      enterKey.label = null;
      ((AnyKey) enterKey).shiftedKeyLabel = null;
      Drawable icon = getIconToDrawForKey(enterKey, false);
      if (icon != null) {
        enterKey.icon = icon;
        enterKey.iconPreview = icon;
      } else {
        CharSequence label = guessLabelForKey(enterKey.getPrimaryCode());
        enterKey.label = label;
        ((AnyKey) enterKey).shiftedKeyLabel = label;
      }
      // making sure something is shown
      if (enterKey.icon == null && TextUtils.isEmpty(enterKey.label)) {
        Logger.i(
            TAG, "Wow. Unknown ACTION ID " + mKeyboardActionType + ". Will default to ENTER icon.");
        // I saw devices (Galaxy Tab 10") which say the action
        // type is 255...
        // D/ASKKbdViewBase( 3594): setKeyboardActionType
        // imeOptions:33554687 action:255
        // which means it is not a known ACTION
        Drawable enterIcon = getIconForKeyCode(KeyCodes.ENTER);
        enterIcon.setState(mDrawableStatesProvider.DRAWABLE_STATE_ACTION_NORMAL);
        enterKey.icon = enterIcon;
        enterKey.iconPreview = enterIcon;
      }
    }
    // these are dynamic keys
    setSpecialKeyIconOrLabel(KeyCodes.MODE_ALPHABET);
    setSpecialKeyIconOrLabel(KeyCodes.MODE_SYMBOLS);
    setSpecialKeyIconOrLabel(KeyCodes.KEYBOARD_MODE_CHANGE);

    mTextWidthCache.clear();
  }

  private void setSpecialKeyIconOrLabel(int keyCode) {
    Keyboard.Key key = findKeyByPrimaryKeyCode(keyCode);
    if (key != null && TextUtils.isEmpty(key.label)) {
      if (key.dynamicEmblem == Keyboard.KEY_EMBLEM_TEXT) {
        key.label = guessLabelForKey(keyCode);
      } else {
        key.icon = getIconForKeyCode(keyCode);
      }
    }
  }

  @NonNull
  private CharSequence guessLabelForKey(int keyCode) {
    switch (keyCode) {
      case KeyCodes.ENTER -> {
        switch (mKeyboardActionType) {
          case EditorInfo.IME_ACTION_DONE:
            return getContext().getText(R.string.label_done_key);
          case EditorInfo.IME_ACTION_GO:
            return getContext().getText(R.string.label_go_key);
          case EditorInfo.IME_ACTION_NEXT:
            return getContext().getText(R.string.label_next_key);
          case 0x00000007: // API 11: EditorInfo.IME_ACTION_PREVIOUS:
            return getContext().getText(R.string.label_previous_key);
          case EditorInfo.IME_ACTION_SEARCH:
            return getContext().getText(R.string.label_search_key);
          case EditorInfo.IME_ACTION_SEND:
            return getContext().getText(R.string.label_send_key);
          default:
            return "";
        }
      }
      case KeyCodes.KEYBOARD_MODE_CHANGE -> {
        if (mKeyboard instanceof GenericKeyboard) {
          return guessLabelForKey(KeyCodes.MODE_ALPHABET);
        } else {
          return guessLabelForKey(KeyCodes.MODE_SYMBOLS);
        }
      }
      case KeyCodes.MODE_ALPHABET -> {
        return mNextAlphabetKeyboardName;
      }
      case KeyCodes.MODE_SYMBOLS -> {
        return mNextSymbolsKeyboardName;
      }
      case KeyCodes.TAB -> {
        return getContext().getText(R.string.label_tab_key);
      }
      case KeyCodes.MOVE_HOME -> {
        return getContext().getText(R.string.label_home_key);
      }
      case KeyCodes.MOVE_END -> {
        return getContext().getText(R.string.label_end_key);
      }
      case KeyCodes.ARROW_DOWN -> {
        return "▼";
      }
      case KeyCodes.ARROW_LEFT -> {
        return "◀";
      }
      case KeyCodes.ARROW_RIGHT -> {
        return "▶";
      }
      case KeyCodes.ARROW_UP -> {
        return "▲";
      }
      default -> {
        return "";
      }
    }
  }

  private Drawable getIconToDrawForKey(Keyboard.Key key, boolean feedback) {
    if (key.dynamicEmblem == Keyboard.KEY_EMBLEM_TEXT) {
      return null;
    }

    if (feedback && key.iconPreview != null) {
      return key.iconPreview;
    }
    if (key.icon != null) {
      if (sMirzaSoftIcons && key.getPrimaryCode() == com.anysoftkeyboard.mirza.MirzaKeyIcon.HALF_SPACE) {
        if (mMirzaSoftHalfSpace == null) {
          mMirzaSoftHalfSpace = getContext().getDrawable(R.drawable.mirza_soft_half_space);
          if (mMirzaSoftHalfSpace != null) KeyboardSupport.updateDrawableBounds(mMirzaSoftHalfSpace);
        }
        if (mMirzaSoftHalfSpace != null) return mMirzaSoftHalfSpace;
      }
      return key.icon;
    }

    return getIconForKeyCode(key.getPrimaryCode());
  }

  @Nullable
  public Drawable getDrawableForKeyCode(int keyCode) {
    if (sMirzaSoftIcons && keyCode == KeyCodes.SHIFT) {
      Drawable soft = mKeysIcons.get(MIRZA_SOFT_SHIFT_SLOT);
      if (soft == null) {
        soft = getContext().getDrawable(R.drawable.mirza_soft_shift_set);
        if (soft != null) {
          mThemeOverlayCombiner.applyOnIcon(soft);
          mKeysIcons.put(MIRZA_SOFT_SHIFT_SLOT, soft);
        }
      }
      if (soft != null) return soft;
    }
    Drawable icon = mKeysIcons.get(keyCode);

    if (icon == null) {
      DrawableBuilder builder = mKeysIconBuilders.get(keyCode);
      if (builder == null) {
        return null; // no builder assigned to the key-code
      }

      // building needed icon
      Logger.d(TAG, "Building icon for key-code %d", keyCode);
      icon = builder.buildDrawable();

      if (icon != null) {
        mThemeOverlayCombiner.applyOnIcon(icon);
        mKeysIcons.put(keyCode, icon);
        Logger.v(TAG, "Current drawable cache size is %d", mKeysIcons.size());
      } else {
        Logger.w(TAG, "Can not find drawable for keyCode %d. Context lost?", keyCode);
      }
    }

    return icon;
  }

  @Nullable
  private Drawable getIconForKeyCode(int keyCode) {
    Drawable icon = getDrawableForKeyCode(keyCode);
    // maybe a drawable state is required
    if (icon != null) {
      switch (keyCode) {
        case KeyCodes.ENTER -> {
          Logger.d(TAG, "Action key action ID is %d", mKeyboardActionType);
          switch (mKeyboardActionType) {
            case EditorInfo.IME_ACTION_DONE:
              icon.setState(mDrawableStatesProvider.DRAWABLE_STATE_ACTION_DONE);
              break;
            case EditorInfo.IME_ACTION_GO:
              icon.setState(mDrawableStatesProvider.DRAWABLE_STATE_ACTION_GO);
              break;
            case EditorInfo.IME_ACTION_SEARCH:
              icon.setState(mDrawableStatesProvider.DRAWABLE_STATE_ACTION_SEARCH);
              break;
            case EditorInfo.IME_ACTION_NONE:
            case EditorInfo.IME_ACTION_UNSPECIFIED:
            default:
              icon.setState(mDrawableStatesProvider.DRAWABLE_STATE_ACTION_NORMAL);
              break;
          }
        }
        case KeyCodes.SHIFT -> {
          if (mKeyboard.isShiftLocked()) {
            icon.setState(mDrawableStatesProvider.DRAWABLE_STATE_MODIFIER_LOCKED);
          } else if (mKeyboard.isShifted()) {
            icon.setState(mDrawableStatesProvider.DRAWABLE_STATE_MODIFIER_PRESSED);
          } else {
            icon.setState(mDrawableStatesProvider.DRAWABLE_STATE_MODIFIER_NORMAL);
          }
        }
        case KeyCodes.CTRL -> {
          if (mKeyboard.isControl()) {
            icon.setState(mDrawableStatesProvider.DRAWABLE_STATE_MODIFIER_PRESSED);
          } else {
            icon.setState(mDrawableStatesProvider.DRAWABLE_STATE_MODIFIER_NORMAL);
          }
        }
      }
    }
    return icon;
  }

  void dismissAllKeyPreviews() {
    /*for (int trackerIndex = 0, trackersCount = mPointerTrackers.size(); trackerIndex < trackersCount; trackerIndex++) {
        PointerTracker tracker = mPointerTrackers.valueAt(trackerIndex);
        tracker.updateKey(NOT_A_KEY);
    }*/
    mKeyPreviewsManager.cancelAllPreviews();
  }

  @Override
  public void hidePreview(int keyIndex, PointerTracker tracker) {
    final Keyboard.Key key = tracker.getKey(keyIndex);
    if (keyIndex != NOT_A_KEY && key != null) {
      mKeyPreviewsManager.hidePreviewForKey(key);
    }
  }

  @Override
  public void showPreview(int keyIndex, PointerTracker tracker) {
    // We should re-draw popup preview when 1) we need to hide the preview,
    // 2) we will show
    // the space key preview and 3) pointer moves off the space key to other
    // letter key, we
    // should hide the preview of the previous key.
    final boolean hidePreviewOrShowSpaceKeyPreview = (tracker == null);
    // If key changed and preview is on or the key is space (language switch
    // is enabled)
    final Keyboard.Key key = hidePreviewOrShowSpaceKeyPreview ? null : tracker.getKey(keyIndex);
    // this will ensure that in case the key is marked as NO preview, we will just dismiss the
    // previous popup.
    if (keyIndex != NOT_A_KEY && key != null) {
      Drawable iconToDraw = getIconToDrawForKey(key, true);

      // Should not draw hint icon in key preview
      if (iconToDraw != null) {
        mKeyPreviewsManager.showPreviewForKey(key, iconToDraw, this, mPreviewPopupTheme);
      } else {
        CharSequence label = tracker.getPreviewText(key);
        if (TextUtils.isEmpty(label)) {
          label = guessLabelForKey(key.getPrimaryCode());
        }

        mKeyPreviewsManager.showPreviewForKey(key, label, this, mPreviewPopupTheme);
      }
    }
  }

  /**
   * Requests a redraw of the entire keyboard. Calling {@link #invalidate} is not sufficient because
   * the keyboard renders the keys to an off-screen buffer and an invalidate() only draws the cached
   * buffer.
   *
   * @see #invalidateKey(Keyboard.Key)
   */
  public void invalidateAllKeys() {
    mDirtyRect.union(0, 0, getWidth(), getHeight());
    invalidate();
  }

  /**
   * Invalidates a key so that it will be redrawn on the next repaint. Use this method if only one
   * key is changing it's content. Any changes that affect the position or size of the key may not
   * be honored.
   *
   * @param key key in the attached {@link Keyboard}.
   * @see #invalidateAllKeys
   */
  @Override
  public void invalidateKey(Keyboard.Key key) {
    if (key == null) {
      return;
    }
    mInvalidatedKey = key;
    markKeyNodeDirty(key);
    // TODO we should clean up this and record key's region to use in
    // onBufferDraw.
    mDirtyRect.union(
        key.x + getPaddingLeft(),
        key.y + getPaddingTop(),
        Keyboard.Key.getEndX(key) + getPaddingLeft(),
        Keyboard.Key.getEndY(key) + getPaddingTop());
    // doOnBufferDrawWithMemProtection(mCanvas);
    invalidate(
        key.x + getPaddingLeft(),
        key.y + getPaddingTop(),
        Keyboard.Key.getEndX(key) + getPaddingLeft(),
        Keyboard.Key.getEndY(key) + getPaddingTop());
  }

  @NonNull
  @Override
  public KeyboardDimens getThemedKeyboardDimens() {
    return mKeyboardDimens;
  }

  public float getLabelTextSize() {
    return mLabelTextSize;
  }

  public float getKeyTextSize() {
    return mKeyTextSize;
  }

  public ThemeResourcesHolder getCurrentResourcesHolder() {
    return mThemeOverlayCombiner.getThemeResources();
  }

  public void setKeyTextColor(ColorStateList keyTextColor) {
    mThemeOverlayCombiner.setThemeTextColor(keyTextColor);
  }

  /**
   * Called when a key is long pressed. By default this will open any popup keyboard associated with
   * this key through the attributes popupLayout and popupCharacters.
   *
   * @param keyboardAddOn the owning keyboard that starts this long-press operation
   * @param key the key that was long pressed
   * @return true if the long press is handled, false otherwise. Subclasses should call the method
   *     on the base class if the subclass doesn't wish to handle the call.
   */
  protected boolean onLongPress(
      AddOn keyboardAddOn, Keyboard.Key key, boolean isSticky, @NonNull PointerTracker tracker) {
    if (key instanceof AnyKey anyKey) {
      if (anyKey.getKeyTags().size() > 0) {
        Object[] tags = anyKey.getKeyTags().toArray();
        for (int tagIndex = 0; tagIndex < tags.length; tagIndex++) {
          tags[tagIndex] = ":" + tags[tagIndex];
        }
        String joinedTags = TextUtils.join(", ", tags);
        final Toast tagsToast =
            Toast.makeText(getContext().getApplicationContext(), joinedTags, Toast.LENGTH_SHORT);
        tagsToast.setGravity(Gravity.CENTER, 0, 0);
        tagsToast.show();
      }
      // Mirza (owner, 28 Dec 2026): with «صفحه‌ی عددی» on, holding «۱۲۳» opens the number page.
      final int primary = anyKey.getPrimaryCode();
      final int longPressCode =
          KeyboardSwitcher.sMirzaNumberPageOnHold
                  && (primary == KeyCodes.MODE_SYMBOLS || primary == KeyCodes.KEYBOARD_MODE_CHANGE)
              ? KeyCodes.MIRZA_NUMBER_PAGE
              : anyKey.longPressCode;
      if (longPressCode != 0) {
        getOnKeyboardActionListener()
            .onKey(longPressCode, key, 0 /*not multi-tap*/, null, true);
        if (!anyKey.repeatable) {
          onCancelEvent(tracker);
        }
        return true;
      }
    }

    return false;
  }

  protected PointerTracker getPointerTracker(@NonNull final MotionEvent motionEvent) {
    final int index = motionEvent.getActionIndex();
    final int id = motionEvent.getPointerId(index);
    return getPointerTracker(id);
  }

  protected PointerTracker getPointerTracker(final int id) {
    final Keyboard.Key[] keys = mKeys;
    final OnKeyboardActionListener listener = mKeyboardActionListener;

    if (mPointerTrackers.get(id) == null) {
      final PointerTracker tracker =
          new PointerTracker(
              id,
              mKeyPressTimingHandler,
              mKeyDetector,
              this,
              getResources().getDimensionPixelOffset(R.dimen.key_hysteresis_distance),
              mSharedPointerTrackersData);
      if (keys != null) {
        tracker.setKeyboard(keys);
      }
      if (listener != null) {
        tracker.setOnKeyboardActionListener(listener);
      }
      mPointerTrackers.put(id, tracker);
    }

    return mPointerTrackers.get(id);
  }

  /**
   * Mirza (owner, 14 Dec 2026: «گاهی گ الکی روشن میمونه»): once the last finger is up, no key is drawn pressed. Some
   * paths take the lift away from the key's tracker (a swipe the gesture detector keeps, a page change under the finger),
   * and the key stayed lit until it was touched again. Runs after every handler, whichever one took the event.
   */
  @Override
  public boolean dispatchTouchEvent(MotionEvent event) {
    final boolean handled = super.dispatchTouchEvent(event);
    final int action = event.getActionMasked();
    if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) && mKeyboard != null) {
      if (releaseLitKeys(mKeyboard)) litKey("lift");
    }
    return handled;
  }

  /** Lets go of every key drawn pressed; true when there was one. */
  private boolean releaseLitKeys(Keyboard keyboard) {
    boolean any = false;
    for (Keyboard.Key key : keyboard.getKeys()) {
      if (key.pressed) {
        key.onReleased();
        invalidateKey(key);
        any = true;
      }
    }
    return any;
  }

  /**
   * Told when a key was lit with no finger on it ("opened", "lift"), or a finger has rested on a letter while
   * another one types ("rest"): how often, never which key. Null: not told.
   */
  @Nullable public static volatile java.util.function.Consumer<String> sMirzaLitKey;

  private static final long LETTER_REST_MS = 1500;

  private static void litKey(String how) {
    final java.util.function.Consumer<String> told = sMirzaLitKey;
    if (told != null) told.accept(how);
  }

  @Override
  public boolean onTouchEvent(@NonNull MotionEvent nativeMotionEvent) {
    if (mKeyboard == null) {
      // I mean, if there isn't any keyboard I'm handling, what's the point?
      return false;
    }

    final int action = nativeMotionEvent.getActionMasked();
    if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN
        || action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
      com.anysoftkeyboard.mirza.MirzaSpeed.touched(nativeMotionEvent.getEventTime());
    }
    if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
      final int down = nativeMotionEvent.getActionIndex();
      com.anysoftkeyboard.mirza.MirzaDiag.touch(nativeMotionEvent.getPointerId(down), nativeMotionEvent.getPressure(down), nativeMotionEvent.getSize(down));
    }
    final int pointerCount = nativeMotionEvent.getPointerCount();
    if (pointerCount > 1) {
      mLastTimeHadTwoFingers =
          SystemClock.elapsedRealtime(); // marking the time. Read isAtTwoFingersState()
    }

    if (mTouchesAreDisabledTillLastFingerIsUp) {
      if (!areTouchesDisabled(nativeMotionEvent) /*this means it was just reset*/) {
        mTouchesAreDisabledTillLastFingerIsUp = false;
        // continue with onTouchEvent flow.
        if (action != MotionEvent.ACTION_DOWN) {
          // swallowing the event.
          // in case this is a DOWN event, we do want to pass it
          return true;
        }
      } else {
        // swallowing touch event until we reset mTouchesAreDisabledTillLastFingerIsUp
        return true;
      }
    }

    final long eventTime = nativeMotionEvent.getEventTime();
    final int index = nativeMotionEvent.getActionIndex();
    final int id = nativeMotionEvent.getPointerId(index);
    final int x = (int) nativeMotionEvent.getX(index);
    final int y = (int) nativeMotionEvent.getY(index);

    if (mKeyPressTimingHandler.isInKeyRepeat()) {
      // It will keep being in the key repeating mode while the key is
      // being pressed.
      if (action == MotionEvent.ACTION_MOVE) {
        return true;
      }
      final PointerTracker tracker = getPointerTracker(id);
      // Key repeating timer will be canceled if 2 or more keys are in
      // action, and current
      // event (UP or DOWN) is non-modifier key.
      // Mirza (owner, 14 Dec 2026): not the lift of a finger already let go when the repeating key went down
      // (onDownEvent): a letter thumb lifting must not stop a held backspace.
      if (pointerCount > 1
          && !tracker.isModifier()
          && (action != MotionEvent.ACTION_POINTER_UP || mPointerQueue.lastIndexOf(tracker) >= 0)) {
        mKeyPressTimingHandler.cancelKeyRepeatTimer();
      }
      // Up event will pass through.
    }

    if (action == MotionEvent.ACTION_MOVE) {
      for (int i = 0; i < pointerCount; i++) {
        PointerTracker tracker = getPointerTracker(nativeMotionEvent.getPointerId(i));
        tracker.onMoveEvent(
            (int) nativeMotionEvent.getX(i), (int) nativeMotionEvent.getY(i), eventTime);
      }
    } else {
      PointerTracker tracker = getPointerTracker(id);
      sendOnXEvent(action, eventTime, x, y, tracker);
      // Mirza (GlitchTip MIRZA-QALAM-1P): Android cancels every finger with one event, which names only the first. A
      // second finger left in the queue kept its key lit, and the next tap typed that key's letter.
      if (action == MotionEvent.ACTION_CANCEL) mPointerQueue.cancelAllPointers();
    }

    return true;
  }

  @NonNull
  public final KeyDetector getKeyDetector() {
    return mKeyDetector;
  }

  protected boolean isFirstDownEventInsideSpaceBar() {
    return false;
  }

  private void sendOnXEvent(
      final int action, final long eventTime, final int x, final int y, PointerTracker tracker) {
    switch (action) {
      case MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
          onDownEvent(tracker, x, y, eventTime);
      case MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
          onUpEvent(tracker, x, y, eventTime);
      case MotionEvent.ACTION_CANCEL -> onCancelEvent(tracker);
    }
  }

  protected void onDownEvent(PointerTracker tracker, int x, int y, long eventTime) {
    if (mPointerQueue.hasRestingLetter(tracker, eventTime - LETTER_REST_MS)) litKey("rest");
    if (tracker.isOnModifierKey(x, y)) {
      // Before processing a down event of modifier key, all pointers
      // already being tracked
      // should be released.
      mPointerQueue.releaseAllPointersExcept(tracker, eventTime);
    } else if (tracker.isOnRepeatableKey(x, y)) {
      // Mirza (owner, 14 Dec 2026): a repeatable key (backspace) acts on its down, a letter on its lift. A letter
      // still held when backspace goes down (fast two-thumb typing) is typed first, so backspace deletes it and not
      // the character before it. Modifiers stay held (Shift + backspace deletes a word).
      mPointerQueue.releaseAllPointersOlderThan(tracker, eventTime);
    }
    tracker.onDownEvent(x, y, eventTime);
    mPointerQueue.add(tracker);
  }

  protected void onUpEvent(PointerTracker tracker, int x, int y, long eventTime) {
    if (tracker.isModifier()) {
      // Before processing an up event of modifier key, all pointers
      // already being tracked
      // should be released.
      mPointerQueue.releaseAllPointersExcept(tracker, eventTime);
    } else {
      int index = mPointerQueue.lastIndexOf(tracker);
      if (index >= 0) {
        mPointerQueue.releaseAllPointersOlderThan(tracker, eventTime);
      } else {
        Logger.w(
            TAG,
            "onUpEvent: corresponding down event not found for pointer %d",
            tracker.mPointerId);
        return;
      }
    }
    tracker.onUpEvent(x, y, eventTime);
    mPointerQueue.remove(tracker);
  }

  protected void onCancelEvent(PointerTracker tracker) {
    tracker.onCancelEvent();
    mPointerQueue.remove(tracker);
  }

  @Nullable
  protected Keyboard.Key findKeyByPrimaryKeyCode(int keyCode) {
    if (getKeyboard() == null) {
      return null;
    }

    for (Keyboard.Key key : getKeyboard().getKeys()) {
      if (key.getPrimaryCode() == keyCode) return key;
    }
    return null;
  }

  @CallSuper
  @Override
  public boolean resetInputView() {
    mKeyPreviewsManager.cancelAllPreviews();
    mKeyPressTimingHandler.cancelAllMessages();
    mPointerQueue.cancelAllPointers();

    return false;
  }

  @Override
  public void onStartTemporaryDetach() {
    mKeyPreviewsManager.cancelAllPreviews();
    mKeyPressTimingHandler.cancelAllMessages();
    super.onStartTemporaryDetach();
  }

  @Override
  public void onViewNotRequired() {
    mDisposables.dispose();
    resetInputView();
    // cleaning up memory
    CompatUtils.unbindDrawable(getBackground());
    clearKeyIconsCache(false);
    mKeysIconBuilders.clear();

    mKeyboardActionListener = null;
    mKeyboard = null;
  }

  @Override
  public void setWatermark(@NonNull List<Drawable> watermark) {}

  private void updatePrefSettings(final String overrideValue) {
    switch (overrideValue) {
      case "auto" -> mTextCaseForceOverrideType = 0;
      case "lower" -> mTextCaseForceOverrideType = 1;
      case "upper" -> mTextCaseForceOverrideType = 2;
      default -> mTextCaseForceOverrideType = -1;
    }
  }

  private void updatePrefSettingsHintTextSizeFactor(final String overrideValue) {
    switch (overrideValue) {
      case "none" -> mHintTextSizeMultiplier = 0f;
      case "small" -> mHintTextSizeMultiplier = 0.7f;
      case "big" -> mHintTextSizeMultiplier = 1.3f;
      default -> mHintTextSizeMultiplier = 1;
    }
  }

  public void setKeyPreviewController(@NonNull KeyPreviewsController controller) {
    mKeyPreviewsManager = controller;
  }

  protected static class KeyPressTimingHandler extends Handler {

    private static final int MSG_REPEAT_KEY = 3;
    private static final int MSG_LONG_PRESS_KEY = 4;

    private final WeakReference<AnyKeyboardViewBase> mKeyboard;
    private boolean mInKeyRepeat;

    KeyPressTimingHandler(AnyKeyboardViewBase keyboard) {
      super(Looper.getMainLooper());
      mKeyboard = new WeakReference<>(keyboard);
    }

    @Override
    public void handleMessage(@NonNull Message msg) {
      AnyKeyboardViewBase keyboard = mKeyboard.get();
      if (keyboard == null) {
        return;
      }
      final PointerTracker tracker = (PointerTracker) msg.obj;
      Keyboard.Key keyForLongPress = tracker.getKey(msg.arg1);
      switch (msg.what) {
        case MSG_REPEAT_KEY -> {
          if (keyForLongPress instanceof AnyKey && ((AnyKey) keyForLongPress).longPressCode != 0) {
            keyboard.onLongPress(
                keyboard.getKeyboard().getKeyboardAddOn(), keyForLongPress, false, tracker);
          } else {
            tracker.repeatKey(msg.arg1);
          }
          startKeyRepeatTimer(keyboard.mKeyRepeatInterval, msg.arg1, tracker);
        }
        case MSG_LONG_PRESS_KEY -> {
          if (keyForLongPress != null
              && keyboard.onLongPress(
                  keyboard.getKeyboard().getKeyboardAddOn(), keyForLongPress, false, tracker)) {
            keyboard.mKeyboardActionListener.onLongPressDone(keyForLongPress);
          }
        }
        default -> super.handleMessage(msg);
      }
    }

    public void startKeyRepeatTimer(long delay, int keyIndex, PointerTracker tracker) {
      mInKeyRepeat = true;
      sendMessageDelayed(obtainMessage(MSG_REPEAT_KEY, keyIndex, 0, tracker), delay);
    }

    void cancelKeyRepeatTimer() {
      mInKeyRepeat = false;
      removeMessages(MSG_REPEAT_KEY);
    }

    boolean isInKeyRepeat() {
      return mInKeyRepeat;
    }

    public void startLongPressTimer(long delay, int keyIndex, PointerTracker tracker) {
      removeMessages(MSG_LONG_PRESS_KEY);
      sendMessageDelayed(obtainMessage(MSG_LONG_PRESS_KEY, keyIndex, 0, tracker), delay);
    }

    public void cancelLongPressTimer() {
      removeMessages(MSG_LONG_PRESS_KEY);
    }

    public void cancelAllMessages() {
      cancelKeyRepeatTimer();
      cancelLongPressTimer();
    }
  }

  static class PointerQueue {
    private final ArrayList<PointerTracker> mQueue = new ArrayList<>();
    private static final PointerTracker[] EMPTY_TRACKERS = new PointerTracker[0];

    public void add(PointerTracker tracker) {
      mQueue.add(tracker);
    }

    /** A finger other than [tracker] went down before [since] and still rests on a letter. */
    boolean hasRestingLetter(PointerTracker tracker, long since) {
      for (int i = 0; i < mQueue.size(); i++) {
        final PointerTracker t = mQueue.get(i);
        if (t != tracker && t.restsOnLetter(since)) return true;
      }
      return false;
    }

    int lastIndexOf(PointerTracker tracker) {
      ArrayList<PointerTracker> queue = mQueue;
      for (int index = queue.size() - 1; index >= 0; index--) {
        PointerTracker t = queue.get(index);
        if (t == tracker) {
          return index;
        }
      }
      return -1;
    }

    void releaseAllPointersOlderThan(final PointerTracker tracker, final long eventTime) {
      // doing a copy to prevent ConcurrentModificationException
      PointerTracker[] trackers = mQueue.toArray(EMPTY_TRACKERS);
      for (PointerTracker t : trackers) {
        if (t == tracker) break;
        if (!t.isModifier()) {
          t.onUpEvent(t.getLastX(), t.getLastY(), eventTime);
          t.setAlreadyProcessed();
          mQueue.remove(t);
        }
      }
    }

    void cancelAllPointers() {
      for (PointerTracker t : mQueue) {
        t.onCancelEvent();
      }
      mQueue.clear();
    }

    void releaseAllPointersExcept(@Nullable PointerTracker tracker, long eventTime) {
      for (PointerTracker t : mQueue) {
        if (t == tracker) {
          continue;
        }
        t.onUpEvent(t.getLastX(), t.getLastY(), eventTime);
        t.setAlreadyProcessed();
      }
      mQueue.clear();
      if (tracker != null) mQueue.add(tracker);
    }

    public void remove(PointerTracker tracker) {
      mQueue.remove(tracker);
    }

    public int size() {
      return mQueue.size();
    }
  }

  private static class TextWidthCacheValue {
    private final float mTextSize;
    private final float mTextWidth;

    private TextWidthCacheValue(float textSize, float textWidth) {
      mTextSize = textSize;
      mTextWidth = textWidth;
    }

    float setCachedValues(Paint paint) {
      paint.setTextSize(mTextSize);
      return mTextWidth;
    }
  }

  private static class TextWidthCacheKey {
    private final CharSequence mLabel;
    private final int mKeyWidth;

    private TextWidthCacheKey(CharSequence label, int keyWidth) {
      mLabel = label;
      mKeyWidth = keyWidth;
    }

    @Override
    public int hashCode() {
      return mLabel.hashCode() + mKeyWidth;
    }

    @Override
    public boolean equals(Object o) {
      return o instanceof TextWidthCacheKey
          && ((TextWidthCacheKey) o).mKeyWidth == mKeyWidth
          && TextUtils.equals(((TextWidthCacheKey) o).mLabel, mLabel);
    }
  }
}
