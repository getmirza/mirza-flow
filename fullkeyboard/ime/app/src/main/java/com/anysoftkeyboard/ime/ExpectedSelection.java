package com.anysoftkeyboard.ime;

import android.os.Bundle;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.inputmethod.CompletionInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputConnectionWrapper;
import android.view.inputmethod.InputContentInfo;
import android.view.inputmethod.TextAttribute;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Mirza (spec س۲, fast typing): where the keyboard's own edits will put the cursor. An app reports
 * the selection some time after each edit. When the person types faster than the app answers, a
 * report of an earlier letter arrives after later letters were written. Such a report is the
 * keyboard's own edit, not the person moving the cursor (LatinIME keeps an expected selection for
 * the same reason).
 *
 * <p>Every edit sent through {@link #wrap} moves the expected selection and is remembered until its
 * report comes or {@link #MAX_AGE_MS} passes. All work is constant time (it runs on the key path).
 */
final class ExpectedSelection {
  /** As long as the engine has always waited for one report of its own edit. */
  static final long MAX_AGE_MS = AnySoftKeyboardSuggestions.MAX_TIME_TO_EXPECT_SELECTION_UPDATE;

  private static final int CAPACITY = 32;

  // The edits still waiting for their report, oldest first, as a ring.
  private final int[] mStarts = new int[CAPACITY];
  private final int[] mEnds = new int[CAPACITY];
  private final long[] mTimes = new long[CAPACITY];
  private int mFirst = 0;
  private int mCount = 0;

  // False: an edit was made whose result only the app knows; the next report says where we are.
  private boolean mKnown = false;
  private int mSelStart = 0;
  private int mSelEnd = 0;
  private int mComposingStart = -1;
  private int mComposingEnd = -1;

  /** A field opened with this selection (negative: the app did not say). */
  void reset(int selStart, int selEnd) {
    mCount = 0;
    mKnown = selStart >= 0 && selEnd >= 0;
    mSelStart = Math.min(selStart, selEnd);
    mSelEnd = Math.max(selStart, selEnd);
    mComposingStart = mComposingEnd = -1;
  }

  /** Own edits are waiting for their report. */
  boolean hasPending() {
    dropOld(SystemClock.uptimeMillis());
    return mCount > 0;
  }

  /**
   * The app reports a selection. True: it is the result of one of the keyboard's own edits that
   * waited for its report (that edit and the ones before it are done). False: something else put
   * the selection there.
   */
  boolean onReport(
      int oldSelStart,
      int oldSelEnd,
      int newSelStart,
      int newSelEnd,
      int candidatesStart,
      int candidatesEnd) {
    dropOld(SystemClock.uptimeMillis());
    for (int i = 0; i < mCount; i++) {
      final int at = (mFirst + i) % CAPACITY;
      if (mStarts[at] == newSelStart && mEnds[at] == newSelEnd) {
        mFirst = (at + 1) % CAPACITY;
        mCount -= i + 1;
        return true;
      }
    }
    // Only the composing region changed: nothing moved, the waiting edits still wait.
    if (oldSelStart == newSelStart && oldSelEnd == newSelEnd && mKnown) return false;
    mCount = 0;
    mKnown = true;
    mSelStart = newSelStart;
    mSelEnd = newSelEnd;
    mComposingStart = candidatesStart;
    mComposingEnd = candidatesEnd;
    return false;
  }

  private void dropOld(long now) {
    while (mCount > 0 && now - mTimes[mFirst] > MAX_AGE_MS) {
      mFirst = (mFirst + 1) % CAPACITY;
      mCount--;
    }
  }

  private void moved(int selStart, int selEnd) {
    mSelStart = Math.max(0, selStart);
    mSelEnd = Math.max(mSelStart, selEnd);
    if (mCount == CAPACITY) {
      mFirst = (mFirst + 1) % CAPACITY;
      mCount--;
    }
    final int at = (mFirst + mCount) % CAPACITY;
    mStarts[at] = mSelStart;
    mEnds[at] = mSelEnd;
    mTimes[at] = SystemClock.uptimeMillis();
    mCount++;
  }

  private void unknown() {
    mKnown = false;
    mCount = 0;
  }

  private boolean hasComposing() {
    return mComposingStart >= 0 && mComposingEnd > mComposingStart;
  }

  /** Text replaces the composing word, or else the selection. */
  private void text(@Nullable CharSequence text, int newCursorPosition, boolean composing) {
    if (!mKnown || text == null) {
      unknown();
      return;
    }
    final int start = hasComposing() ? mComposingStart : mSelStart;
    replaced(start, text.length(), newCursorPosition);
    mComposingStart = composing && text.length() > 0 ? start : -1;
    mComposingEnd = composing && text.length() > 0 ? start + text.length() : -1;
  }

  private void replaced(int start, int length, int newCursorPosition) {
    final int at =
        newCursorPosition > 0
            ? start + length + newCursorPosition - 1
            : start + newCursorPosition;
    moved(at, at);
  }

  private void deleted(int before) {
    if (!mKnown || before < 0) {
      unknown();
      return;
    }
    // As Android's own text fields do it: what is deleted lies before the composing word too.
    final int from = hasComposing() ? Math.min(mSelStart, mComposingStart) : mSelStart;
    final int gone = Math.min(before, from);
    if (hasComposing()) {
      mComposingStart -= gone;
      mComposingEnd -= gone;
    }
    moved(mSelStart - gone, mSelEnd - gone);
  }

  @NonNull
  InputConnection wrap(@NonNull InputConnection target) {
    return new Connection(target);
  }

  /** The framework's own sendKeyChar writes through the app's connection: one character. */
  void onSendKeyChar(char c) {
    // A new line may be the field's action, and a key beside a composing word: the app decides.
    if (c == '\n' || hasComposing()) unknown();
    else text(" ", 1, false);
  }

  /** The app's connection, with the place of the cursor after each edit noted first. */
  private final class Connection extends InputConnectionWrapper {
    Connection(InputConnection target) {
      super(target, false);
    }

    @Override
    public boolean commitText(CharSequence text, int newCursorPosition) {
      text(text, newCursorPosition, false);
      return super.commitText(text, newCursorPosition);
    }

    @Override
    public boolean commitText(
        @NonNull CharSequence text, int newCursorPosition, @Nullable TextAttribute textAttribute) {
      text(text, newCursorPosition, false);
      return super.commitText(text, newCursorPosition, textAttribute);
    }

    @Override
    public boolean setComposingText(CharSequence text, int newCursorPosition) {
      text(text, newCursorPosition, true);
      return super.setComposingText(text, newCursorPosition);
    }

    @Override
    public boolean setComposingText(
        @NonNull CharSequence text, int newCursorPosition, @Nullable TextAttribute textAttribute) {
      text(text, newCursorPosition, true);
      return super.setComposingText(text, newCursorPosition, textAttribute);
    }

    @Override
    public boolean setComposingRegion(int start, int end) {
      mComposingStart = Math.min(start, end);
      mComposingEnd = Math.max(start, end);
      return super.setComposingRegion(start, end);
    }

    @Override
    public boolean setComposingRegion(int start, int end, @Nullable TextAttribute textAttribute) {
      mComposingStart = Math.min(start, end);
      mComposingEnd = Math.max(start, end);
      return super.setComposingRegion(start, end, textAttribute);
    }

    @Override
    public boolean finishComposingText() {
      mComposingStart = mComposingEnd = -1;
      return super.finishComposingText();
    }

    @Override
    public boolean deleteSurroundingText(int beforeLength, int afterLength) {
      deleted(beforeLength);
      return super.deleteSurroundingText(beforeLength, afterLength);
    }

    @Override
    public boolean deleteSurroundingTextInCodePoints(int beforeLength, int afterLength) {
      unknown(); // how many characters that is, only the text tells
      return super.deleteSurroundingTextInCodePoints(beforeLength, afterLength);
    }

    @Override
    public boolean setSelection(int start, int end) {
      if (mKnown && start >= 0 && end >= 0) moved(Math.min(start, end), Math.max(start, end));
      else unknown();
      return super.setSelection(start, end);
    }

    @Override
    public boolean replaceText(
        int start,
        int end,
        @NonNull CharSequence text,
        int newCursorPosition,
        @Nullable TextAttribute textAttribute) {
      if (mKnown && start >= 0) {
        mComposingStart = mComposingEnd = -1;
        replaced(Math.min(start, end), text.length(), newCursorPosition);
      } else {
        unknown();
      }
      return super.replaceText(start, end, text, newCursorPosition, textAttribute);
    }

    // What these do, the app decides (a key, a paste, an undo, the field's action).
    @Override
    public boolean sendKeyEvent(KeyEvent event) {
      unknown();
      return super.sendKeyEvent(event);
    }

    @Override
    public boolean commitCompletion(CompletionInfo text) {
      unknown();
      return super.commitCompletion(text);
    }

    @Override
    public boolean performContextMenuAction(int id) {
      unknown();
      return super.performContextMenuAction(id);
    }

    @Override
    public boolean performEditorAction(int editorAction) {
      unknown();
      return super.performEditorAction(editorAction);
    }

    @Override
    public boolean commitContent(
        @NonNull InputContentInfo inputContentInfo, int flags, @Nullable Bundle opts) {
      unknown();
      return super.commitContent(inputContentInfo, flags, opts);
    }
  }
}
