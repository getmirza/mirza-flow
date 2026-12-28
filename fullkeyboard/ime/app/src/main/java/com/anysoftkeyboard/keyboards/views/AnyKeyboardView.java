/*
 * Copyright (c) 2016 Menny Even-Danan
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

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Point;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.animation.Animation;
import androidx.annotation.NonNull;
import com.anysoftkeyboard.addons.AddOn;
import com.anysoftkeyboard.api.KeyCodes;
import com.anysoftkeyboard.base.utils.Logger;
import com.anysoftkeyboard.gesturetyping.GestureTrailTheme;
import com.anysoftkeyboard.gesturetyping.GestureTypingPathDraw;
import com.anysoftkeyboard.gesturetyping.GestureTypingPathDrawHelper;
import com.anysoftkeyboard.ime.InputViewBinder;
import com.anysoftkeyboard.keyboardextensions.KeyboardExtension;
import com.anysoftkeyboard.keyboards.AnyKeyboard;
import com.anysoftkeyboard.keyboards.AnyKeyboard.AnyKey;
import com.anysoftkeyboard.keyboards.ExternalAnyKeyboard;
import com.anysoftkeyboard.keyboards.Keyboard;
import com.anysoftkeyboard.keyboards.Keyboard.Row;
import com.anysoftkeyboard.prefs.AnimationsLevel;
import com.anysoftkeyboard.rx.GenericOnError;
import com.anysoftkeyboard.theme.KeyboardTheme;
import com.menny.android.anysoftkeyboard.AnyApplication;
import com.menny.android.anysoftkeyboard.R;
import java.util.ArrayList;
import java.util.List;
import net.evendanan.pixel.MainChild;

public class AnyKeyboardView extends AnyKeyboardViewWithExtraDraw
    implements InputViewBinder, ActionsStripSupportedChild, MainChild {

  private static final int DELAY_BEFORE_POPPING_UP_EXTENSION_KBD = 35; // milliseconds
  private static final String TAG = "ASKKbdView";
  private final int mExtensionKeyboardPopupOffset;
  private final Point mFirstTouchPoint = new Point(0, 0);
  private final GestureDetector mGestureDetector;
  private final int mWatermarkDimen;
  private final int mWatermarkMargin;
  private final List<Drawable> mWatermarks = new ArrayList<>();
  private AnimationsLevel mAnimationLevel;
  private boolean mExtensionVisible = false;
  private int mExtensionKeyboardYActivationPoint;
  private int mExtensionKeyboardYDismissPoint;
  private int mDismissYValue = Integer.MAX_VALUE;
  private Keyboard.Key mExtensionKey;
  private Keyboard.Key mUtilityKey;
  private Keyboard.Key mSpaceBarKey = null;
  private boolean mIsFirstDownEventInsideSpaceBar = false;
  private Animation mInAnimation;
  // List of motion events for tracking gesture typing
  private GestureTypingPathDraw mGestureDrawingHelper;
  private boolean mGestureTypingPathShouldBeDrawn = false;
  private boolean mIsStickyExtensionKeyboard;
  private int mExtraBottomOffset;
  private int mWatermarkEdgeX = 0;
  private long mExtensionKeyboardAreaEntranceTime = -1;
  private boolean mDismissTriggeredByCurrentTouch;
  // Mirza (پ۸, Gboard; A7 review 1): a slide that starts on the space bar moves the cursor, or switches the language
  // (ن۲, owner 27 Nov; the listener decides). Start rule: the finger is SPACE_SLIDE_START_DP sideways from where it
  // went down AND the touch is SPACE_SLIDE_MIN_MS old, so a quick tap, even a sideways brush, always types its space.
  // From SPACE_SLIDE_HOLD_CANCEL_DP sideways the long press is cancelled and the swipe detector no longer sees the
  // touch. One step per SPACE_SLIDE_STEP_DP after the start.
  private static final float SPACE_SLIDE_HOLD_CANCEL_DP = 6f;
  private static final float SPACE_SLIDE_START_DP = 16f;
  // Mirza (owner, 7 Dec 2026): a quick language flick needs a wider swipe than a cursor slide so fast typing slips on
  // space never enter language-switch mode or drop the space.
  private static final float SPACE_SLIDE_FLICK_START_DP = 28f;
  private static final float SPACE_DISMISS_TRAVEL_DP = 36f;
  private static final float SPACE_SLIDE_STEP_DP = 10f;
  private static final long SPACE_SLIDE_MIN_MS = 150;
  // Mirza (owner, 29 Nov, Samsung): a finger that rests on space this long before the slide starts holds the cursor:
  // it moves one place per step sideways and one line per SPACE_SLIDE_LINE_DP up or down. Quicker, the slide is a
  // flick that switches the language (setting on), with no wait at all, also when the finger lifts before any move.
  public static final long SPACE_SLIDE_HOLD_MS = 400;
  private static final float SPACE_SLIDE_LINE_DP = 24f;
  private final float mSpaceSlideLinePx;
  // Mirza (coordinator, 3 Dec, iPhone): one held slide reaches any line. A finger pushed above the keys, or resting at
  // their bottom edge (within SPACE_SLIDE_EDGE_DP), keeps moving lines: the first after SPACE_SLIDE_EDGE_FIRST_MS, then
  // one per SPACE_SLIDE_EDGE_EVERY_MS until it leaves the edge or lifts.
  private static final float SPACE_SLIDE_EDGE_DP = 8f;
  private static final long SPACE_SLIDE_EDGE_FIRST_MS = 300;
  private static final long SPACE_SLIDE_EDGE_EVERY_MS = 120;
  private final float mSpaceSlideEdgePx;
  /** -1: the finger is above the keys, 1: at their bottom edge, 0: neither. */
  private int mSpaceSlideEdge;
  private final Runnable mSpaceSlideEdgeRepeat =
      new Runnable() {
        @Override
        public void run() {
          final MirzaSpaceSlide slide = sMirzaSpaceSlide;
          if (!mSpaceSliding || !mSpaceSlideHeld || mSpaceSlideEdge == 0 || slide == null) return;
          slide.onSpaceSlideLine(mSpaceSlideEdge < 0);
          postDelayed(this, SPACE_SLIDE_EDGE_EVERY_MS);
        }
      };
  /** This slide holds the cursor (it began after a rest of SPACE_SLIDE_HOLD_MS): up and down move lines. */
  private boolean mSpaceSlideHeld;
  private float mSpaceSlideAnchorY;
  private final float mSpaceSlideHoldCancelPx;
  private final float mSpaceSlideStartPx;
  private final float mSpaceSlideFlickStartPx;
  private final float mSpaceDismissTravelPx;
  private final float mSpaceSlideStepPx;
  /** This touch started on space, moved sideways and may become a slide: the swipe detector does not see it. */
  private boolean mSpaceSlideCandidate;
  /** This touch can no longer become a slide (a second finger came first). */
  private boolean mSpaceSlideBlocked;
  private boolean mSpaceSliding;
  private int mSpaceSlidePointerId = -1;
  /** When this touch went down (its own DOWN; some event sources give each event a new down time). */
  private long mSpaceSlideDownTime;
  private float mSpaceSlideAnchorX;

  /** Mirza: who acts on a space-bar slide (set by the Mirza app); null sends the engine's swipes. */
  public interface MirzaSpaceSlide {
    /** {@code held}: the finger rested on space before it moved, so the slide holds the cursor (owner, 29 Nov). */
    void onSpaceSlideStart(boolean held);

    /** One line up or down, in a held slide only. */
    default void onSpaceSlideLine(boolean up) {}

    /**
     * A second finger touched while the slide goes on (as on the iPhone): from now until the slide ends, the slide
     * moves the end of a selection that starts at the cursor.
     */
    default void onSpaceSlideSelect() {}

    /** A quick sideways flick switches the language: no wait before it starts, and a lift past the start counts. */
    default boolean flickSwitchesLanguage() {
      return false;
    }

    void onSpaceSlideStep(boolean left);

    void onSpaceSlideEnd();

    /** True if this slide actually moved the cursor or switched the language (owner, 7 Dec 2026: else emit space). */
    default boolean didSpaceSlideAct() {
      return true;
    }

    /**
     * True while the space bar's long press must wait for the finger to lift (ن۲; owner, 27 Nov: "we HOLD the space
     * bar and move left and right"): a finger held on space, however long, can still slide.
     */
    default boolean longPressWaitsForRelease() {
      return false;
    }
  }

  public static volatile MirzaSpaceSlide sMirzaSpaceSlide;

  /**
   * Mirza (coordinator, 3 Dec, iPhone): a finger that slides off «۱۲۳» opens the symbols page there and then; the key it
   * lifts on is typed (the app brings the letters back). Set by the Mirza app; null keeps the engine's behaviour.
   */
  public interface MirzaSymbolsSlide {
    /** The letters are shown, so a slide off «۱۲۳» may open the symbols. */
    boolean symbolsSlideAllowed();

    /** Opens the symbols page for a slide. */
    void openSymbolsForSlide();
  }

  public static volatile MirzaSymbolsSlide sMirzaSymbolsSlide;

  /** This touch went down on «۱۲۳» over the letters: it may slide to a symbol, so it is never a swipe gesture. */
  private boolean mSymbolsSlideTouch;

  /**
   * Mirza (owner, 6 Dec 2026): disable legacy whole-keyboard swipe actions (which stole fast letter swipes and
   * switched language or symbols); keep backspace delete-word and space slide.
   */
  public static volatile boolean sMirzaDisableKeyboardSwipes = false;
  private boolean mMirzaDeleteSwipeTouch;

  private boolean isDeleteKeyAt(float x, float y) {
    final AnyKeyboard keyboard = getKeyboard();
    if (keyboard == null) return false;
    final int ix = (int) x;
    final int iy = (int) y;
    for (Keyboard.Key key : keyboard.getKeys()) {
      if (key.getPrimaryCode() == KeyCodes.DELETE && key.isInside(ix, iy)) return true;
    }
    return false;
  }

  private boolean isSymbolsSlideStart(float x, float y) {
    final MirzaSymbolsSlide slide = sMirzaSymbolsSlide;
    final Keyboard keyboard = getKeyboard();
    if (slide == null || keyboard == null || !slide.symbolsSlideAllowed()) return false;
    for (Keyboard.Key key : keyboard.getKeys()) {
      final int code = key.getPrimaryCode();
      if ((code == KeyCodes.MODE_SYMBOLS || code == KeyCodes.KEYBOARD_MODE_CHANGE) && key.isInside((int) x, (int) y)) {
        return true;
      }
    }
    return false;
  }

  public AnyKeyboardView(Context context, AttributeSet attrs) {
    this(context, attrs, 0);
  }

  public AnyKeyboardView(Context context, AttributeSet attrs, int defStyle) {
    super(context, attrs, defStyle);

    mWatermarkDimen = getResources().getDimensionPixelOffset(R.dimen.watermark_size);
    mWatermarkMargin = getResources().getDimensionPixelOffset(R.dimen.watermark_margin);
    mGestureDetector =
        AnyApplication.getDeviceSpecific()
            .createGestureDetector(getContext(), new AskGestureEventsListener(this));
    mGestureDetector.setIsLongpressEnabled(false);
    final float density = getResources().getDisplayMetrics().density;
    mSpaceSlideHoldCancelPx = SPACE_SLIDE_HOLD_CANCEL_DP * density;
    mSpaceSlideStartPx = SPACE_SLIDE_START_DP * density;
    mSpaceSlideFlickStartPx = SPACE_SLIDE_FLICK_START_DP * density;
    mSpaceDismissTravelPx = SPACE_DISMISS_TRAVEL_DP * density;
    mSpaceSlideStepPx = SPACE_SLIDE_STEP_DP * density;
    mSpaceSlideLinePx = SPACE_SLIDE_LINE_DP * density;
    mSpaceSlideEdgePx = SPACE_SLIDE_EDGE_DP * density;

    mExtensionKeyboardPopupOffset = 0;
    mDisposables.add(
        AnyApplication.prefs(context)
            .getBoolean(
                R.string.settings_key_extension_keyboard_enabled,
                R.bool.settings_default_extension_keyboard_enabled)
            .asObservable()
            .subscribe(
                enabled -> {
                  if (enabled) {
                    mExtensionKeyboardYActivationPoint =
                        getResources()
                            .getDimensionPixelOffset(R.dimen.extension_keyboard_reveal_point);
                  } else {
                    mExtensionKeyboardYActivationPoint = Integer.MIN_VALUE;
                  }
                },
                GenericOnError.onError("settings_key_extension_keyboard_enabled")));

    mInAnimation = null;

    mDisposables.add(
        mAnimationLevelSubject.subscribe(
            value -> mAnimationLevel = value, GenericOnError.onError("mAnimationLevelSubject")));
    mDisposables.add(
        AnyApplication.prefs(context)
            .getBoolean(
                R.string.settings_key_is_sticky_extesion_keyboard,
                R.bool.settings_default_is_sticky_extesion_keyboard)
            .asObservable()
            .subscribe(
                sticky -> mIsStickyExtensionKeyboard = sticky,
                GenericOnError.onError("settings_key_is_sticky_extesion_keyboard")));
  }

  /** The system bar's room under the keys (the bottom window inset), set by the container. */
  @Override
  public void setBottomOffset(int extraBottomOffset) {
    mExtraBottomOffset = Math.max(0, extraBottomOffset);
    setPadding(getPaddingLeft(), getPaddingTop(), getPaddingRight(), getPaddingBottom());
    requestLayout();
  }

  @Override
  public void setPadding(int left, int top, int right, int bottom) {
    // whatever sets the padding (say, the theme), the bottom is the system bar's room plus the room above it.
    super.setPadding(left, top, right, mirzaBottomPadding(top, bottom));
  }

  /**
   * Mirza (owner, 14 Dec 2026: «فاصله‌های زیر کیبرد تا حد امکان کمتر و فاصله‌ی نوار بالا و پایین برابر»): under the
   * last row lies the system bar's room and, above it, as much room as lies between the top bar and the first row (the
   * top padding and the gap a keyboard starts with), no more. The engine kept at least a watermark's room (15dp) there,
   * an empty band under the keys when the system bar takes no room; the private-mode watermark now draws over the
   * bottom edge instead. The same room for every keyboard (letters, symbols, pad), so the height never changes.
   */
  private int mirzaBottomPadding(int top, int themeBottom) {
    final int above =
        getThemedKeyboardDimens() == null
            ? themeBottom
            : top + (int) getThemedKeyboardDimens().getRowVerticalGap();
    return mExtraBottomOffset + Math.max(0, above);
  }

  @Override
  public void setKeyboardTheme(@NonNull KeyboardTheme theme) {
    super.setKeyboardTheme(theme);

    mExtensionKeyboardYDismissPoint = getThemedKeyboardDimens().getNormalKeyHeight();

    mGestureDrawingHelper =
        GestureTypingPathDrawHelper.create(
            this::invalidate,
            GestureTrailTheme.fromThemeResource(
                getContext(),
                theme.getPackageContext(),
                theme.getResourceMapping(),
                theme.getGestureTrailThemeResId()));
  }

  @Override
  protected KeyDetector createKeyDetector(final float slide) {
    return new ProximityKeyDetector();
  }

  @Override
  protected boolean onLongPress(
      AddOn keyboardAddOn, Keyboard.Key key, boolean isSticky, @NonNull PointerTracker tracker) {
    if (mAnimationLevel == AnimationsLevel.None) {
      mMiniKeyboardPopup.setAnimationStyle(0);
    } else if (mExtensionVisible
        && mMiniKeyboardPopup.getAnimationStyle() != R.style.ExtensionKeyboardAnimation) {
      mMiniKeyboardPopup.setAnimationStyle(R.style.ExtensionKeyboardAnimation);
    } else if (!mExtensionVisible
        && mMiniKeyboardPopup.getAnimationStyle() != R.style.MiniKeyboardAnimation) {
      mMiniKeyboardPopup.setAnimationStyle(R.style.MiniKeyboardAnimation);
    }
    return super.onLongPress(keyboardAddOn, key, isSticky, tracker);
  }

  @Override
  protected void setKeyboard(@NonNull AnyKeyboard newKeyboard, float verticalCorrection) {
    mExtensionKey = null;
    mExtensionVisible = false;

    mUtilityKey = null;
    super.setKeyboard(newKeyboard, verticalCorrection);
    setProximityCorrectionEnabled(true);

    // looking for the space-bar, so I'll be able to detect swipes starting
    // at it
    mSpaceBarKey = null;
    for (Keyboard.Key aKey : newKeyboard.getKeys()) {
      if (aKey.getPrimaryCode() == KeyCodes.SPACE) {
        mSpaceBarKey = aKey;
        break;
      }
    }

    final Keyboard.Key lastKey = newKeyboard.getKeys().get(newKeyboard.getKeys().size() - 1);
    mWatermarkEdgeX = Keyboard.Key.getEndX(lastKey);
    mDismissYValue =
        newKeyboard.getHeight()
            + getResources().getDimensionPixelOffset(R.dimen.dismiss_keyboard_point);
  }

  @Override
  protected int getKeyboardStyleResId(KeyboardTheme theme) {
    return theme.getThemeResId();
  }

  @Override
  protected int getKeyboardIconsStyleResId(KeyboardTheme theme) {
    return theme.getIconsThemeResId();
  }

  @Override
  protected final boolean isFirstDownEventInsideSpaceBar() {
    return mIsFirstDownEventInsideSpaceBar;
  }

  /**
   * Mirza (پ۸, Gboard's space bar; A7 review 1). See the start rule at SPACE_SLIDE_START_DP. Follows the finger that
   * went down on space by its pointer id; a second finger before the start means no slide; the slide ends when that
   * finger lifts, on cancel, or on a new touch (a lost UP). Not after a hold has acted (touches disabled), not while a
   * popup is open. Constant work per move event; the cursor work is the listener's.
   */
  private boolean handleSpaceSlide(@NonNull MotionEvent me) {
    final int action = me.getActionMasked();
    if (action == MotionEvent.ACTION_DOWN) {
      if (mSpaceSliding) endSpaceSlide(); // the last touch's UP never came
      mSpaceSlideCandidate = false;
      mSpaceSlideBlocked = false;
      mSpaceSlidePointerId = me.getPointerId(0);
      mSpaceSlideDownTime = me.getEventTime();
      return false;
    }
    if (!mSpaceSliding) {
      if (action == MotionEvent.ACTION_POINTER_DOWN) mSpaceSlideBlocked = true;
      final boolean lift = action == MotionEvent.ACTION_UP;
      if ((action != MotionEvent.ACTION_MOVE && !lift)
          || mSpaceSlideBlocked
          || !mIsFirstDownEventInsideSpaceBar
          || mMiniKeyboardPopup.isShowing()
          || areTouchesDisabled(me)) {
        return false;
      }
      final int index = me.findPointerIndex(mSpaceSlidePointerId);
      if (index < 0) return false;
      final float dx = me.getX(index) - mFirstTouchPoint.x;
      final float dy = me.getY(index) - mFirstTouchPoint.y;
      final long age = me.getEventTime() - mSpaceSlideDownTime;
      final MirzaSpaceSlide listener = sMirzaSpaceSlide;
      final boolean held = age >= SPACE_SLIDE_HOLD_MS;
      final boolean flick = !held && listener != null && listener.flickSwitchesLanguage();
      if (held && !lift) {
        // A held finger may go any way: up and down move lines.
        if (Math.max(Math.abs(dx), Math.abs(dy)) < mSpaceSlideStartPx) return false;
        mKeyPressTimingHandler.cancelLongPressTimer();
        startSpaceSlide(true);
        final boolean sideways = Math.abs(dx) >= Math.abs(dy);
        final boolean left = dx < 0;
        mSpaceSlideAnchorX = sideways ? mFirstTouchPoint.x + (left ? -mSpaceSlideStartPx : mSpaceSlideStartPx) : mFirstTouchPoint.x;
        mSpaceSlideAnchorY = mFirstTouchPoint.y;
        if (sideways) spaceSlideStep(left);
        spaceSlideSteps(me.getX(index));
        spaceSlideLines(me.getY(index));
        spaceSlideEdge(me.getY(index));
        return true;
      }
      if (Math.abs(dx) <= Math.abs(dy)) return false;
      if (!mSpaceSlideCandidate && Math.abs(dx) >= mSpaceSlideHoldCancelPx) {
        mSpaceSlideCandidate = true;
        mKeyPressTimingHandler.cancelLongPressTimer(); // a sideways finger is not a hold
      }
      final float neededDx = flick ? mSpaceSlideFlickStartPx : mSpaceSlideStartPx;
      if (Math.abs(dx) < neededDx || (!flick && age < SPACE_SLIDE_MIN_MS)) {
        return false;
      }
      if (flick && Math.abs(dx) < Math.abs(dy) * 1.5f) {
        return false;
      }
      if (lift && !flick) return false;
      startSpaceSlide(false);
      // The first step at the start distance, then the steps the finger has already covered past it.
      final boolean left = dx < 0;
      mSpaceSlideAnchorX = mFirstTouchPoint.x + (left ? -neededDx : neededDx);
      spaceSlideStep(left);
      spaceSlideSteps(me.getX(index));
      if (lift) { // a flick that lifted before any move reached the start: type space if it did not act
        final boolean acted = listener == null || listener.didSpaceSlideAct();
        endSpaceSlide();
        areTouchesDisabled(me);
        if (!acted && mSpaceBarKey != null) {
          mKeyboardActionListener.onKey(
              KeyCodes.SPACE, mSpaceBarKey, 0, new int[] {KeyCodes.SPACE}, true);
          mKeyboardActionListener.onRelease(KeyCodes.SPACE);
        }
      }
      return true;
    }
    final int index = me.findPointerIndex(mSpaceSlidePointerId);
    if (action == MotionEvent.ACTION_MOVE) {
      if (index >= 0) {
        spaceSlideSteps(me.getX(index));
        if (mSpaceSlideHeld) {
          spaceSlideLines(me.getY(index));
          spaceSlideEdge(me.getY(index));
        }
      }
    } else if (action == MotionEvent.ACTION_POINTER_DOWN
        && me.getPointerId(me.getActionIndex()) != mSpaceSlidePointerId) {
      final MirzaSpaceSlide slide = sMirzaSpaceSlide;
      if (slide != null) slide.onSpaceSlideSelect();
    } else if (action == MotionEvent.ACTION_UP
        || action == MotionEvent.ACTION_CANCEL
        || (action == MotionEvent.ACTION_POINTER_UP
            && me.getPointerId(me.getActionIndex()) == mSpaceSlidePointerId)) {
      final MirzaSpaceSlide slide = sMirzaSpaceSlide;
      final boolean acted = slide == null || slide.didSpaceSlideAct();
      final boolean emitSpaceOnNoOp =
          action != MotionEvent.ACTION_CANCEL
              && !acted
              && (!mSpaceSlideHeld || me.getEventTime() - mSpaceSlideDownTime < MIRZA_SPACE_HOLD_MS)
              && mSpaceBarKey != null;
      endSpaceSlide();
      areTouchesDisabled(me); // the last finger is up: touches work again
      if (emitSpaceOnNoOp) {
        mKeyboardActionListener.onKey(
            KeyCodes.SPACE, mSpaceBarKey, 0, new int[] {KeyCodes.SPACE}, true);
        mKeyboardActionListener.onRelease(KeyCodes.SPACE);
      }
    }
    return true;
  }

  private boolean isSpaceKeyIndex(int keyIndex) {
    if (keyIndex < 0 || getKeyboard() == null) return false;
    final List<Keyboard.Key> keys = getKeyboard().getKeys();
    return keyIndex < keys.size() && keys.get(keyIndex) == mSpaceBarKey;
  }

  private void startSpaceSlide(boolean held) {
    mSpaceSliding = true;
    mSpaceSlideHeld = held;
    disableTouchesTillFingersAreUp();
    final MirzaSpaceSlide slide = sMirzaSpaceSlide;
    if (slide != null) slide.onSpaceSlideStart(held);
  }

  /** Starts or stops the line repeat of a finger at the keys' top or bottom edge (held slides only). */
  private void spaceSlideEdge(float y) {
    final int edge = y < 0 ? -1 : (y >= getHeight() - mSpaceSlideEdgePx ? 1 : 0);
    if (edge == mSpaceSlideEdge) return;
    mSpaceSlideEdge = edge;
    removeCallbacks(mSpaceSlideEdgeRepeat);
    if (edge != 0) postDelayed(mSpaceSlideEdgeRepeat, SPACE_SLIDE_EDGE_FIRST_MS);
  }

  private void spaceSlideLines(float y) {
    float delta = y - mSpaceSlideAnchorY;
    while (Math.abs(delta) >= mSpaceSlideLinePx) {
      final boolean up = delta < 0;
      final MirzaSpaceSlide slide = sMirzaSpaceSlide;
      if (slide != null) slide.onSpaceSlideLine(up);
      mSpaceSlideAnchorY += up ? -mSpaceSlideLinePx : mSpaceSlideLinePx;
      delta = y - mSpaceSlideAnchorY;
    }
  }

  /**
   * Mirza (ن۲; owner, 27 Nov: "we HOLD the space bar and move left and right"): while the listener asks for it, the
   * space bar's long press has no timer (PointerTracker.startLongPressTimer), so a finger can rest any time and still
   * slide. The long press acts here instead, when a single finger that was down MIRZA_SPACE_HOLD_MS and did not slide
   * lifts on the space bar; the lift then goes on as after any long press. Constant work, on the lift only.
   */
  private void spaceLongPressOnRelease(@NonNull MotionEvent me, @NonNull PointerTracker tracker) {
    final MirzaSpaceSlide slide = sMirzaSpaceSlide;
    final Keyboard.Key key = mSpaceBarKey;
    if (me.getActionMasked() != MotionEvent.ACTION_UP
        || slide == null
        || key == null
        || !mIsFirstDownEventInsideSpaceBar
        || mSpaceSlideBlocked
        || me.getEventTime() - mSpaceSlideDownTime < MIRZA_SPACE_HOLD_MS
        || mMiniKeyboardPopup.isShowing()
        || tracker.isInGestureTyping()
        || !key.isInside((int) me.getX(), (int) me.getY())
        || !slide.longPressWaitsForRelease()) {
      return;
    }
    if (onLongPress(getKeyboard().getKeyboardAddOn(), key, false, tracker)) {
      mKeyboardActionListener.onLongPressDone(key);
    }
  }

  private void spaceSlideSteps(float x) {
    float delta = x - mSpaceSlideAnchorX;
    while (Math.abs(delta) >= mSpaceSlideStepPx) {
      final boolean left = delta < 0;
      spaceSlideStep(left);
      mSpaceSlideAnchorX += left ? -mSpaceSlideStepPx : mSpaceSlideStepPx;
      delta = x - mSpaceSlideAnchorX;
    }
  }

  private void spaceSlideStep(boolean left) {
    final MirzaSpaceSlide slide = sMirzaSpaceSlide;
    if (slide != null) slide.onSpaceSlideStep(left);
    else if (left) mKeyboardActionListener.onSwipeLeft(false);
    else mKeyboardActionListener.onSwipeRight(false);
  }

  private void endSpaceSlide() {
    mSpaceSliding = false;
    mSpaceSlideEdge = 0;
    removeCallbacks(mSpaceSlideEdgeRepeat);
    final MirzaSpaceSlide slide = sMirzaSpaceSlide;
    if (slide != null) slide.onSpaceSlideEnd();
  }

  @Override
  public boolean onTouchEvent(@NonNull MotionEvent me) {
    if (getKeyboard() == null) {
      // I mean, if there isn't any keyboard I'm handling, what's the point?
      return false;
    }

    if (handleSpaceSlide(me)) return true;

    if (areTouchesDisabled(me)) {
      mGestureTypingPathShouldBeDrawn = false;
      return super.onTouchEvent(me);
    }

    final int action = me.getActionMasked();

    PointerTracker pointerTracker = getPointerTracker(me);
    spaceLongPressOnRelease(me, pointerTracker);
    if (action == MotionEvent.ACTION_DOWN) {
      mSymbolsSlideTouch = isSymbolsSlideStart(me.getX(), me.getY());
      mMirzaDeleteSwipeTouch = sMirzaDisableKeyboardSwipes && isDeleteKeyAt(me.getX(), me.getY());
    }
    mGestureTypingPathShouldBeDrawn = pointerTracker.isInGestureTyping();
    mGestureDrawingHelper.handleTouchEvent(me);
    // Gesture detector must be enabled only when mini-keyboard is not
    // on the screen.
    if (!mMiniKeyboardPopup.isShowing()
        && !mGestureTypingPathShouldBeDrawn
        && !mSpaceSlideCandidate // Mirza: a sideways touch on space is a tap or a cursor slide, never a swipe
        && !mSymbolsSlideTouch // Mirza: a slide from «۱۲۳» goes to a key, it is not a swipe
        && (!sMirzaDisableKeyboardSwipes || mMirzaDeleteSwipeTouch) // Mirza: fast letter swipes must never switch language or symbols
        && mGestureDetector.onTouchEvent(me)) {
      Logger.d(TAG, "Gesture detected!");
      mKeyPressTimingHandler.cancelAllMessages();
      dismissAllKeyPreviews();
      return true;
    }

    if (action == MotionEvent.ACTION_DOWN) {
      mGestureTypingPathShouldBeDrawn = false;
      mDismissTriggeredByCurrentTouch = false;

      mFirstTouchPoint.x = (int) me.getX();
      mFirstTouchPoint.y = (int) me.getY();
      mIsFirstDownEventInsideSpaceBar =
          mSpaceBarKey != null
              && (mSpaceBarKey.isInside(mFirstTouchPoint.x, mFirstTouchPoint.y)
                  || (getKeyDetector() != null
                      && isSpaceKeyIndex(
                          getKeyDetector()
                              .getKeyIndexAndNearbyCodes(
                                  mFirstTouchPoint.x, mFirstTouchPoint.y, null))));
    } else if (action != MotionEvent.ACTION_MOVE) {
      mGestureTypingPathShouldBeDrawn = false;
    }

    // If the motion event is outside (up or down) the keyboard and it's a MOVE event
    // coming even before the first MOVE event into the extension/bottom area.
    // The touch must have started on the keyboard itself (at or above the dismiss
    // line): touches starting in the bottom system-padding area are taps on dead
    // space, not swipe-down-to-hide gestures. Only fire once per touch, since a
    // single swipe generates many MOVE events.
    if (action == MotionEvent.ACTION_MOVE
        && !mDismissTriggeredByCurrentTouch
        && me.getY() > mDismissYValue
        && mFirstTouchPoint.y <= mDismissYValue
        // Mirza (owner, 7 Dec): a tap that rolls a few dp past the bottom edge is still a tap, not a swipe down.
        && me.getY() - mFirstTouchPoint.y >= (mIsFirstDownEventInsideSpaceBar ? mSpaceDismissTravelPx : mSpaceSlideStartPx)) {
      mDismissTriggeredByCurrentTouch = true;
      MotionEvent cancel =
          MotionEvent.obtain(
              me.getDownTime(),
              me.getEventTime(),
              MotionEvent.ACTION_CANCEL,
              me.getX(),
              me.getY(),
              0);
      super.onTouchEvent(cancel);
      mGestureDetector.onTouchEvent(cancel);
      cancel.recycle();
      mKeyboardActionListener.onSwipeDown();
      // Touch handled
      return true;
    }
    if (!mIsFirstDownEventInsideSpaceBar
        && me.getY() < mExtensionKeyboardYActivationPoint
        && !mMiniKeyboardPopup.isShowing()
        && !mExtensionVisible
        && action == MotionEvent.ACTION_MOVE) {
      if (mExtensionKeyboardAreaEntranceTime <= 0) {
        mExtensionKeyboardAreaEntranceTime = SystemClock.uptimeMillis();
      }

      if (SystemClock.uptimeMillis() - mExtensionKeyboardAreaEntranceTime
          > DELAY_BEFORE_POPPING_UP_EXTENSION_KBD) {
        KeyboardExtension extKbd = ((ExternalAnyKeyboard) getKeyboard()).getExtensionLayout();
        if (extKbd == null || extKbd.getKeyboardResId() == AddOn.INVALID_RES_ID) {
          Logger.i(TAG, "No extension keyboard");
          return super.onTouchEvent(me);
        } else {
          // telling the main keyboard that the last touch was
          // canceled
          MotionEvent cancel =
              MotionEvent.obtain(
                  me.getDownTime(),
                  me.getEventTime(),
                  MotionEvent.ACTION_CANCEL,
                  me.getX(),
                  me.getY(),
                  0);
          super.onTouchEvent(cancel);
          cancel.recycle();

          mExtensionVisible = true;
          dismissAllKeyPreviews();
          if (mExtensionKey == null) {
            mExtensionKey = new AnyKey(new Row(getKeyboard()), getThemedKeyboardDimens());
            mExtensionKey.edgeFlags = 0;
            mExtensionKey.height = 1;
            mExtensionKey.width = 1;
            mExtensionKey.popupResId = extKbd.getKeyboardResId();
            mExtensionKey.externalResourcePopupLayout = mExtensionKey.popupResId != 0;
            mExtensionKey.x = getWidth() / 2;
            mExtensionKey.y = mExtensionKeyboardPopupOffset;
          }
          // so the popup will be right above your finger.
          mExtensionKey.x = ((int) me.getX());

          onLongPress(extKbd, mExtensionKey, mIsStickyExtensionKeyboard, getPointerTracker(me));
          return true;
        }
      } else {
        return super.onTouchEvent(me);
      }
    } else if (mExtensionVisible && me.getY() > mExtensionKeyboardYDismissPoint) {
      // closing the popup
      dismissPopupKeyboard();
      return true;
    } else {
      return super.onTouchEvent(me);
    }
  }

  @Override
  protected void onUpEvent(PointerTracker tracker, int x, int y, long eventTime) {
    super.onUpEvent(tracker, x, y, eventTime);
    mIsFirstDownEventInsideSpaceBar = false;
  }

  @Override
  protected void onCancelEvent(PointerTracker tracker) {
    super.onCancelEvent(tracker);
    mIsFirstDownEventInsideSpaceBar = false;
  }

  @Override
  public boolean dismissPopupKeyboard() {
    mExtensionKeyboardAreaEntranceTime = -1;
    mExtensionVisible = false;
    return super.dismissPopupKeyboard();
  }

  public void openUtilityKeyboard() {
    dismissAllKeyPreviews();
    if (mUtilityKey == null) {
      mUtilityKey = new AnyKey(new Row(getKeyboard()), getThemedKeyboardDimens());
      mUtilityKey.edgeFlags = Keyboard.EDGE_BOTTOM;
      mUtilityKey.height = 0;
      mUtilityKey.width = 0;
      mUtilityKey.popupResId = R.xml.ext_kbd_utility_utility;
      mUtilityKey.externalResourcePopupLayout = false;
      mUtilityKey.x = getWidth() / 2;
      mUtilityKey.y =
          getHeight() - getPaddingBottom() - getThemedKeyboardDimens().getSmallKeyHeight();
    }
    showMiniKeyboardForPopupKey(mDefaultAddOn, mUtilityKey, true);
  }

  public void requestInAnimation(Animation animation) {
    if (mAnimationLevel != AnimationsLevel.None) {
      mInAnimation = animation;
    } else {
      mInAnimation = null;
    }
  }

  @Override
  public void onDraw(Canvas canvas) {
    final boolean keyboardChanged = mKeyboardChanged;
    super.onDraw(canvas);
    // switching animation
    if (mAnimationLevel != AnimationsLevel.None && keyboardChanged && (mInAnimation != null)) {
      startAnimation(mInAnimation);
      mInAnimation = null;
    }

    if (mGestureTypingPathShouldBeDrawn) {
      mGestureDrawingHelper.draw(canvas);
    }

    // showing any requested watermark
    float watermarkX = mWatermarkEdgeX;
    final float watermarkY = getHeight() - mWatermarkDimen - mWatermarkMargin;
    for (Drawable watermark : mWatermarks) {
      watermarkX -= (mWatermarkDimen + mWatermarkMargin);
      canvas.translate(watermarkX, watermarkY);
      watermark.draw(canvas);
      canvas.translate(-watermarkX, -watermarkY);
    }
  }

  @Override
  public void setWatermark(@NonNull List<Drawable> watermarks) {
    mWatermarks.clear();
    mWatermarks.addAll(watermarks);
    for (Drawable watermark : mWatermarks) {
      watermark.setBounds(0, 0, mWatermarkDimen, mWatermarkDimen);
    }
    invalidate();
  }
}
