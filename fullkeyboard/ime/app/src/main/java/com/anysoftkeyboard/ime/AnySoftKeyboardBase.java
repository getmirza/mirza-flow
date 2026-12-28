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

package com.anysoftkeyboard.ime;

import android.annotation.SuppressLint;
import android.content.res.Configuration;
import android.graphics.drawable.Drawable;
import android.inputmethodservice.InputMethodService;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Toast;
import androidx.annotation.CallSuper;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.core.util.Supplier;
import com.anysoftkeyboard.base.utils.GCUtils;
import com.anysoftkeyboard.base.utils.Logger;
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewWithMiniKeyboard;
import com.anysoftkeyboard.keyboards.views.KeyboardViewContainerView;
import com.anysoftkeyboard.keyboards.views.OnKeyboardActionListener;
import com.anysoftkeyboard.prefs.AnimationsLevel;
import com.anysoftkeyboard.rx.GenericOnError;
import com.anysoftkeyboard.ui.dev.DeveloperUtils;
import com.anysoftkeyboard.utils.ModifierKeyState;
import com.menny.android.anysoftkeyboard.AnyApplication;
import com.menny.android.anysoftkeyboard.BuildConfig;
import com.menny.android.anysoftkeyboard.R;
import io.reactivex.disposables.CompositeDisposable;
import java.util.List;
import net.evendanan.pixel.GeneralDialogController;

public abstract class AnySoftKeyboardBase extends InputMethodService
    implements OnKeyboardActionListener, GeneralDialogController.OnDialogStateChangedListener {
  protected static final String TAG = "ASK";

  protected static final long ONE_FRAME_DELAY = 1000L / 60L;

  private boolean mIsDialogShowing = false;
  private Object mBackCallbackToken = null;
  @Nullable private MainKeyboardBackAnimationHelper mDismissAnimationHelper = null;
  private boolean mInputViewStarted = false;
  private AnimationsLevel mAnimationsLevel = AnimationsLevel.Some;
  private final CompositeDisposable mServiceDisposables = new CompositeDisposable();

  private static final ExtractedTextRequest EXTRACTED_TEXT_REQUEST = new ExtractedTextRequest();
  private static final ExtractedTextRequest SELECTION_ONLY_REQUEST = new ExtractedTextRequest();

  static {
    SELECTION_ONLY_REQUEST.hintMaxChars = 1;
    SELECTION_ONLY_REQUEST.hintMaxLines = 1;
  }

  private KeyboardViewContainerView mInputViewContainer;
  private InputViewBinder mInputView;
  private InputMethodManager mInputMethodManager;

  // NOTE: These two are dangerous to use, as they may point to
  // an inaccurate position (in cases where onSelectionUpdate is delayed).
  protected int mGlobalCursorPositionDangerous = 0;
  protected int mGlobalSelectionStartPositionDangerous = 0;
  protected int mGlobalCandidateStartPositionDangerous = 0;
  protected int mGlobalCandidateEndPositionDangerous = 0;

  // Mirza (spec س۲): where the keyboard's own edits put the cursor, to know their late reports.
  private final ExpectedSelection mExpectedSelection = new ExpectedSelection();
  @Nullable private InputConnection mEditConnectionTarget;
  @Nullable private InputConnection mEditConnection;
  private boolean mOwnSelectionReport = false;
  // After a report that left own edits waiting: if no other report comes, the field is read once
  // and the edits it already holds stop waiting a moment later. The read is not inside a key
  // press, but it runs on the main thread and waits for the app's answer. The wait is
  // longer than a busy app's pause between two reports (the fast-typing tests: 300 ms), and far
  // shorter than the 1.5 s an edit waits by itself.
  private static final long OWN_EDITS_READ_DELAY = 700;
  private static final long OWN_EDITS_DROP_DELAY = 100;
  private final android.os.Handler mOwnEditsHandler =
      new android.os.Handler(android.os.Looper.getMainLooper());
  private final Runnable mReadForOwnEdits = this::readForOwnEdits;
  private final Runnable mDropReadOwnEdits = this::dropReadOwnEdits;

  protected final ModifierKeyState mShiftKeyState =
      new ModifierKeyState(true /*supports locked state*/);
  protected final ModifierKeyState mControlKeyState =
      new ModifierKeyState(false /*does not support locked state*/);

  @NonNull protected final CompositeDisposable mInputSessionDisposables = new CompositeDisposable();
  private int mOrientation;

  @Override
  @CallSuper
  public void onCreate() {
    Logger.i(
        TAG,
        "****** AnySoftKeyboard v%s (%d) service started.",
        BuildConfig.VERSION_NAME,
        BuildConfig.VERSION_CODE);
    super.onCreate();
    mOrientation = getResources().getConfiguration().orientation;
    if (!BuildConfig.DEBUG && DeveloperUtils.hasTracingRequested(getApplicationContext())) {
      try {
        DeveloperUtils.startTracing();
        Toast.makeText(getApplicationContext(), R.string.debug_tracing_starting, Toast.LENGTH_SHORT)
            .show();
      } catch (Exception e) {
        // see issue https://github.com/AnySoftKeyboard/AnySoftKeyboard/issues/105
        // I might get a "Permission denied" error.
        e.printStackTrace();
        Toast.makeText(
                getApplicationContext(), R.string.debug_tracing_starting_failed, Toast.LENGTH_LONG)
            .show();
      }
    }

    mInputMethodManager = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);

    mServiceDisposables.add(
        AnimationsLevel.createPrefsObservable(this)
            .subscribe(
                animationsLevel -> mAnimationsLevel = animationsLevel,
                GenericOnError.onError("AnimationsLevel")));
  }

  @Nullable
  public final InputViewBinder getInputView() {
    return mInputView;
  }

  @Nullable
  public KeyboardViewContainerView getInputViewContainer() {
    return mInputViewContainer;
  }

  protected abstract String getSettingsInputMethodId();

  protected InputMethodManager getInputMethodManager() {
    return mInputMethodManager;
  }

  @Override
  public void onComputeInsets(@NonNull Insets outInsets) {
    super.onComputeInsets(outInsets);
    if (!isFullscreenMode()) {
      outInsets.contentTopInsets = outInsets.visibleTopInsets;
    }
  }

  /**
   * Mirza hook (wave 2b review R3): the connection the keyboard writes through. The framework accessor {@link
   * #getCurrentInputConnection()} stays the app's own connection (Android's content-permission check compares it);
   * a Mirza service may return a connection that notes its own edits here.
   */
  protected InputConnection getEditConnection() {
    final InputConnection target = getCurrentInputConnection();
    if (target != mEditConnectionTarget) {
      mEditConnectionTarget = target;
      mEditConnection = target == null ? null : mExpectedSelection.wrap(target);
    }
    return mEditConnection;
  }

  @Override
  @CallSuper
  public void onStartInput(android.view.inputmethod.EditorInfo attribute, boolean restarting) {
    super.onStartInput(attribute, restarting);
    mExpectedSelection.reset(attribute.initialSelStart, attribute.initialSelEnd);
  }

  // The framework's own key sending writes through the app's connection, past the edit
  // connection: a new line and a digit as a key (sendDownUpKeyEvents), any other character as text.
  @Override
  public void sendKeyChar(char charCode) {
    if (charCode != '\n' && (charCode < '0' || charCode > '9')) mExpectedSelection.onChar();
    super.sendKeyChar(charCode);
  }

  @Override
  public void sendDownUpKeyEvents(int keyEventCode) {
    mExpectedSelection.onKeyDown(keyEventCode);
    super.sendDownUpKeyEvents(keyEventCode);
  }

  /**
   * Mirza (spec س۲): the last selection report was the late answer to one of the keyboard's own
   * edits while later own edits still wait for theirs, not a move of the cursor by the person or
   * the app.
   */
  protected boolean isOwnSelectionReport() {
    return mOwnSelectionReport;
  }

  /**
   * Mirza (spec س۲): the person moves the cursor through the keyboard, past the edit connection (a
   * slide on the space bar). No report after this is a late one of an earlier edit.
   */
  protected void forgetUnreportedOwnEdits() {
    mExpectedSelection.forget();
  }

  /**
   * Mirza (spec س۲): the keyboard marks a composing word through a connection that may not be the
   * edit connection (the delayed restart of suggestions gets the app's own).
   */
  protected void noteOwnComposingRegion(int start, int end) {
    mExpectedSelection.onComposingRegion(start, end);
  }

  /**
   * Mirza (spec س۲, review 2 A): an app may send one report for several edits. The edits it did
   * not report would wait, and a tap on a place one of them passed would be taken for its late
   * report. So when a report leaves own edits waiting and no other report follows, the selection
   * is read once.
   */
  private void readForOwnEdits() {
    if (!mExpectedSelection.hasPending()) return;
    final int[] selection = readSelection();
    if (selection == null) return; // no answer: the waiting edits end by their age
    if (mExpectedSelection.onRead(selection[0], selection[1])) {
      // The app holds every edit; a report it sent for them is in the queue by now.
      mOwnEditsHandler.postDelayed(mDropReadOwnEdits, OWN_EDITS_DROP_DELAY);
    } else {
      forgetUnreportedOwnEdits();
    }
  }

  private void dropReadOwnEdits() {
    mExpectedSelection.dropRead();
    // The read told where the cursor is: that stays known. Only the engine's wait for a report ends.
    if (!mExpectedSelection.hasPending()) onOwnEditsAllReported();
  }

  /** Mirza (spec س۲): no own edit waits for a report any more, and the cursor's place is known. */
  protected void onOwnEditsAllReported() {}

  @Nullable
  private int[] readSelection() {
    final InputConnection ic = getCurrentInputConnection();
    if (ic == null) return null;
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
      final android.view.inputmethod.SurroundingText around = ic.getSurroundingText(0, 0, 0);
      if (around != null && around.getOffset() >= 0) {
        return new int[] {
          around.getOffset() + around.getSelectionStart(),
          around.getOffset() + around.getSelectionEnd()
        };
      }
    }
    // Before Android 12, or an app that does not say where its text starts: the selection comes
    // with extracted text. One character is asked for; an app that ignores that copies its field.
    final ExtractedText extracted = ic.getExtractedText(SELECTION_ONLY_REQUEST, 0);
    if (extracted == null) return null;
    return new int[] {
      extracted.startOffset + extracted.selectionStart,
      extracted.startOffset + extracted.selectionEnd
    };
  }

  /**
   * Mirza (22 Dec 2026): the keyboard's own composing word ends at [position], where the cursor
   * is, and every own edit has been reported.
   */
  protected boolean isOwnComposingWordEndingAt(int position) {
    return mExpectedSelection.composingEndsAt(position);
  }

  /** Mirza (spec س۲): the keyboard's own edits still wait for the app's selection report. */
  protected boolean hasUnreportedOwnEdits() {
    return mExpectedSelection.hasPending();
  }

  public void sendDownUpKeyEvents(int keyEventCode, int metaState) {
    InputConnection ic = getEditConnection();
    if (ic == null) return;
    long eventTime = SystemClock.uptimeMillis();
    ic.sendKeyEvent(
        new KeyEvent(
            eventTime,
            eventTime,
            KeyEvent.ACTION_DOWN,
            keyEventCode,
            0,
            metaState,
            KeyCharacterMap.VIRTUAL_KEYBOARD,
            0,
            KeyEvent.FLAG_SOFT_KEYBOARD | KeyEvent.FLAG_KEEP_TOUCH_MODE));
    ic.sendKeyEvent(
        new KeyEvent(
            eventTime,
            SystemClock.uptimeMillis(),
            KeyEvent.ACTION_UP,
            keyEventCode,
            0,
            metaState,
            KeyCharacterMap.VIRTUAL_KEYBOARD,
            0,
            KeyEvent.FLAG_SOFT_KEYBOARD | KeyEvent.FLAG_KEEP_TOUCH_MODE));
  }

  public abstract void deleteLastCharactersFromInput(int countToDelete);

  @CallSuper
  public void onAddOnsCriticalChange() {
    hideWindow();
  }

  @Override
  public View onCreateInputView() {
    if (mInputView != null) mInputView.onViewNotRequired();
    mInputView = null;

    GCUtils.getInstance()
        .performOperationWithMemRetry(
            TAG,
            () -> {
              mInputViewContainer = createInputViewContainer();
              mInputViewContainer.setBackgroundResource(R.drawable.ask_wallpaper);
            });

    mInputView = mInputViewContainer.getStandardKeyboardView();
    if (mInputView instanceof AnyKeyboardViewWithMiniKeyboard) {
      ((AnyKeyboardViewWithMiniKeyboard) mInputView)
          .setOnPopupShownListener(
              showing -> {
                updateBackCallbackState();
                if (mInputViewContainer != null) {
                  mInputViewContainer.setDimmed(showing);
                }
              });
    }
    mInputViewContainer.setOnKeyboardActionListener(this);
    mInputViewContainer.resetPredictiveBackProgress();
    setupInputViewWatermark();

    return mInputViewContainer;
  }

  @Override
  public void setInputView(View view) {
    super.setInputView(view);
    updateSoftInputWindowLayoutParameters();
  }

  @Override
  public void updateFullscreenMode() {
    super.updateFullscreenMode();
    updateSoftInputWindowLayoutParameters();
  }

  @Override
  public void onConfigurationChanged(Configuration newConfig) {
    ((AnyApplication) getApplication()).setNewConfigurationToAllAddOns(newConfig);
    super.onConfigurationChanged(newConfig);
    if (newConfig.orientation != mOrientation) {
      var lastOrientation = mOrientation;
      mOrientation = newConfig.orientation;
      onOrientationChanged(lastOrientation, mOrientation);
    }
  }

  protected int getCurrentOrientation() {
    // must use the current configuration, since mOrientation may lag a bit.
    return getResources().getConfiguration().orientation;
  }

  @CallSuper
  protected void onOrientationChanged(int oldOrientation, int newOrientation) {}

  private void updateSoftInputWindowLayoutParameters() {
    final Window window = getWindow().getWindow();
    // Override layout parameters to expand {@link SoftInputWindow} to the entire screen.
    // See {@link InputMethodService#setinputView(View)} and
    // {@link SoftInputWindow#updateWidthHeight(WindowManager.LayoutParams)}.
    updateLayoutHeightOf(window, ViewGroup.LayoutParams.MATCH_PARENT);
    // This method may be called before {@link #setInputView(View)}.
    if (mInputViewContainer != null) {
      // In non-fullscreen mode, {@link InputView} and its parent inputArea should expand to
      // the entire screen and be placed at the bottom of {@link SoftInputWindow}.
      // In fullscreen mode, these shouldn't expand to the entire screen and should be
      // coexistent with {@link #mExtractedArea} above.
      // See {@link InputMethodService#setInputView(View) and
      // com.android.internal.R.layout.input_method.xml.
      final View inputArea = window.findViewById(android.R.id.inputArea);

      updateLayoutHeightOf(
          (View) inputArea.getParent(),
          isFullscreenMode()
              ? ViewGroup.LayoutParams.MATCH_PARENT
              : ViewGroup.LayoutParams.WRAP_CONTENT);
      updateLayoutGravityOf((View) inputArea.getParent(), Gravity.BOTTOM);
    }
  }

  private static void updateLayoutHeightOf(final Window window, final int layoutHeight) {
    final WindowManager.LayoutParams params = window.getAttributes();
    if (params != null && params.height != layoutHeight) {
      params.height = layoutHeight;
      window.setAttributes(params);
    }
  }

  private static void updateLayoutHeightOf(final View view, final int layoutHeight) {
    final ViewGroup.LayoutParams params = view.getLayoutParams();
    if (params != null && params.height != layoutHeight) {
      params.height = layoutHeight;
      view.setLayoutParams(params);
    }
  }

  private static void updateLayoutGravityOf(final View view, final int layoutGravity) {
    final ViewGroup.LayoutParams lp = view.getLayoutParams();
    if (lp instanceof LinearLayout.LayoutParams) {
      final LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) lp;
      if (params.gravity != layoutGravity) {
        params.gravity = layoutGravity;
        view.setLayoutParams(params);
      }
    } else if (lp instanceof FrameLayout.LayoutParams) {
      final FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) lp;
      if (params.gravity != layoutGravity) {
        params.gravity = layoutGravity;
        view.setLayoutParams(params);
      }
    } else {
      throw new IllegalArgumentException(
          "Layout parameter doesn't have gravity: " + lp.getClass().getName());
    }
  }

  @CallSuper
  @NonNull
  protected List<Drawable> generateWatermark() {
    return ((AnyApplication) getApplication()).getInitialWatermarksList();
  }

  protected final void setupInputViewWatermark() {
    final InputViewBinder inputView = getInputView();
    if (inputView != null) {
      inputView.setWatermark(generateWatermark());
    }
  }

  @SuppressLint("InflateParams")
  protected KeyboardViewContainerView createInputViewContainer() {
    return (KeyboardViewContainerView)
        getLayoutInflater().inflate(R.layout.main_keyboard_layout, null);
  }

  @CallSuper
  protected boolean handleCloseRequest() {
    // meaning, I didn't do anything with this request.
    return false;
  }

  /** This will ask the OS to hide all views of AnySoftKeyboard. */
  @Override
  public void hideWindow() {
    while (handleCloseRequest()) {
      Logger.i(TAG, "Still have stuff to close. Trying handleCloseRequest again.");
    }
    if (mInputViewContainer != null) {
      mInputViewContainer.resetPredictiveBackProgress();
    }
    super.hideWindow();
  }

  @Override
  public void onWindowHidden() {
    super.onWindowHidden();
    com.anysoftkeyboard.mirza.MirzaDiag.window(false);
    mInputViewStarted = false;
    if (mInputViewContainer != null) {
      mInputViewContainer.resetPredictiveBackProgress();
    }
    updateBackCallbackState();
  }

  @Override
  public void onDestroy() {
    if (mDismissAnimationHelper != null) {
      mDismissAnimationHelper.unregister();
      mDismissAnimationHelper = null;
    }
    if (mBackCallbackToken != null) {
      AnyApplication.getDeviceSpecific()
          .unregisterBackGestureHandler(getWindow(), mBackCallbackToken);
      mBackCallbackToken = null;
    }
    mServiceDisposables.dispose();
    mInputSessionDisposables.dispose();
    if (getInputView() != null) getInputView().onViewNotRequired();
    mInputView = null;

    super.onDestroy();
  }

  @Override
  public void onDialogStateChanged(boolean isShowing) {
    mIsDialogShowing = isShowing;
    updateBackCallbackState();
  }

  protected boolean hasStuffToClose() {
    return mIsDialogShowing || isPopupKeyboardShowing();
  }

  protected boolean isPopupKeyboardShowing() {
    final var inputView = getInputView();
    if (inputView instanceof AnyKeyboardViewWithMiniKeyboard) {
      return ((AnyKeyboardViewWithMiniKeyboard) inputView).isPopupKeyboardShowing();
    }
    return false;
  }

  protected void updateBackCallbackState() {
    final boolean hasStuffToClose = hasStuffToClose();
    // mDismissAnimationHelper and mBackCallbackToken are strictly mutually exclusive:
    // when popup/dialog is showing, mDismissAnimationHelper is unregistered before
    // mBackCallbackToken
    // is registered, avoiding priority clashes on the window's back dispatcher.
    if (hasStuffToClose) {
      if (mDismissAnimationHelper != null) {
        mDismissAnimationHelper.unregister();
        mDismissAnimationHelper = null;
        com.anysoftkeyboard.mirza.MirzaDiag.back(false, com.anysoftkeyboard.mirza.MirzaDiag.BACK_DISMISS_ANIMATION, false, false);
      }
      if (mBackCallbackToken == null) {
        mBackCallbackToken =
            AnyApplication.getDeviceSpecific()
                .registerBackGestureHandler(getWindow(), this::handleCloseRequest);
        com.anysoftkeyboard.mirza.MirzaDiag.back(true, com.anysoftkeyboard.mirza.MirzaDiag.BACK_CLOSE_CALLBACK, mIsDialogShowing, isPopupKeyboardShowing());
      }
    } else {
      if (mBackCallbackToken != null) {
        AnyApplication.getDeviceSpecific()
            .unregisterBackGestureHandler(getWindow(), mBackCallbackToken);
        mBackCallbackToken = null;
        com.anysoftkeyboard.mirza.MirzaDiag.back(false, com.anysoftkeyboard.mirza.MirzaDiag.BACK_CLOSE_CALLBACK, mIsDialogShowing, isPopupKeyboardShowing());
      }
      if (mInputViewStarted) {
        if (mDismissAnimationHelper == null) {
          mDismissAnimationHelper = createDismissAnimationHelper();
          if (mDismissAnimationHelper != null) {
            mDismissAnimationHelper.register();
            com.anysoftkeyboard.mirza.MirzaDiag.back(true, com.anysoftkeyboard.mirza.MirzaDiag.BACK_DISMISS_ANIMATION, false, false);
          }
        }
      } else {
        if (mDismissAnimationHelper != null) {
          mDismissAnimationHelper.unregister();
          mDismissAnimationHelper = null;
          com.anysoftkeyboard.mirza.MirzaDiag.back(false, com.anysoftkeyboard.mirza.MirzaDiag.BACK_DISMISS_ANIMATION, false, false);
        }
      }
    }
  }

  protected boolean areAnimationsEnabled() {
    if (mAnimationsLevel == AnimationsLevel.None) return false;
    try {
      float durationScale =
          Settings.Global.getFloat(
              getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
      float transitionScale =
          Settings.Global.getFloat(
              getContentResolver(), Settings.Global.TRANSITION_ANIMATION_SCALE, 1f);
      return durationScale > 0f && transitionScale > 0f;
    } catch (Exception e) {
      return true;
    }
  }

  @VisibleForTesting @Nullable
  Supplier<MainKeyboardBackAnimationHelper> mDismissAnimationHelperFactory = null;

  @VisibleForTesting
  protected MainKeyboardBackAnimationHelper createDismissAnimationHelper() {
    if (mDismissAnimationHelperFactory != null) {
      return mDismissAnimationHelperFactory.get();
    }
    return MainKeyboardBackAnimationHelper.create(
        () -> {
          final var dialog = getWindow();
          return dialog != null ? dialog.getWindow() : null;
        },
        this::getInputViewContainer,
        this::hideWindow,
        this::areAnimationsEnabled);
  }

  @VisibleForTesting
  public void setDismissAnimationHelperFactory(
      @Nullable Supplier<MainKeyboardBackAnimationHelper> factory) {
    mDismissAnimationHelperFactory = factory;
  }

  @VisibleForTesting
  @Nullable
  public MainKeyboardBackAnimationHelper getDismissAnimationHelper() {
    return mDismissAnimationHelper;
  }

  @Override
  @CallSuper
  public void onStartInputView(android.view.inputmethod.EditorInfo info, boolean restarting) {
    super.onStartInputView(info, restarting);
    mInputViewStarted = true;
    updateBackCallbackState();
  }

  @Override
  @CallSuper
  public void onFinishInputView(boolean finishingInput) {
    super.onFinishInputView(finishingInput);
    mInputViewStarted = false;
    if (mInputViewContainer != null) {
      mInputViewContainer.resetPredictiveBackProgress();
    }
    updateBackCallbackState();
  }

  @Override
  @CallSuper
  public void onFinishInput() {
    super.onFinishInput();
    mOwnEditsHandler.removeCallbacks(mReadForOwnEdits);
    mOwnEditsHandler.removeCallbacks(mDropReadOwnEdits);
    mInputSessionDisposables.clear();
    mGlobalCursorPositionDangerous = 0;
    mGlobalSelectionStartPositionDangerous = 0;
    mGlobalCandidateStartPositionDangerous = 0;
    mGlobalCandidateEndPositionDangerous = 0;
  }

  protected abstract boolean isSelectionUpdateDelayed();

  @Nullable
  protected ExtractedText getExtractedText() {
    final InputConnection connection = getEditConnection();
    if (connection == null) {
      return null;
    }
    return connection.getExtractedText(EXTRACTED_TEXT_REQUEST, 0);
  }

  // TODO SHOULD NOT USE THIS METHOD AT ALL!
  protected int getCursorPosition() {
    if (isSelectionUpdateDelayed()) {
      ExtractedText extracted = getExtractedText();
      if (extracted == null) {
        return 0;
      }
      mGlobalCursorPositionDangerous = extracted.startOffset + extracted.selectionEnd;
      mGlobalSelectionStartPositionDangerous = extracted.startOffset + extracted.selectionStart;
    }
    return mGlobalCursorPositionDangerous;
  }

  @Override
  public void onUpdateSelection(
      int oldSelStart,
      int oldSelEnd,
      int newSelStart,
      int newSelEnd,
      int candidatesStart,
      int candidatesEnd) {
    if (BuildConfig.DEBUG) {
      Logger.d(
          TAG,
          "onUpdateSelection: oss=%d, ose=%d, nss=%d, nse=%d, cs=%d, ce=%d",
          oldSelStart,
          oldSelEnd,
          newSelStart,
          newSelEnd,
          candidatesStart,
          candidatesEnd);
    }
    mOwnSelectionReport =
        mExpectedSelection.onReport(
            oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd);
    mOwnEditsHandler.removeCallbacks(mReadForOwnEdits);
    mOwnEditsHandler.removeCallbacks(mDropReadOwnEdits);
    if (mExpectedSelection.hasPending()) {
      mOwnEditsHandler.postDelayed(mReadForOwnEdits, OWN_EDITS_READ_DELAY);
    }
    mGlobalCursorPositionDangerous = newSelEnd;
    mGlobalSelectionStartPositionDangerous = newSelStart;
    mGlobalCandidateStartPositionDangerous = candidatesStart;
    mGlobalCandidateEndPositionDangerous = candidatesEnd;
  }

  @Override
  public void onCancel() {
    // the user released their finger outside of any key... okay. I have nothing to do about
    // that.
  }
}
