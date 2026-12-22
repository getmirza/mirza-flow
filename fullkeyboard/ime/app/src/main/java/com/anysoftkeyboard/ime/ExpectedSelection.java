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

  // How many edits were ever kept: the edit at place i of the ring is number mPushed - mCount + i.
  private long mPushed = 0;

  // True: where the cursor is, is a guess (the field did not say, or an edit was made whose result
  // only the app knows). The edits from number mGuessFrom on are right in their distance from each
  // other, and the first report that matches no waiting edit says where they really are. The edits
  // before that number are known places.
  private boolean mGuess = true;
  private long mGuessFrom = 0;
  // The edits before this number were in the field when it was last read (onRead).
  private long mReadBelow = 0;
  private int mSelStart = 0;
  private int mSelEnd = 0;
  private int mComposingStart = -1;
  private int mComposingEnd = -1;

  /** A field opened with this selection (negative: the app did not say). */
  void reset(int selStart, int selEnd) {
    mCount = 0;
    mGuess = selStart < 0 || selEnd < 0;
    mGuessFrom = mPushed;
    mSelStart = mGuess ? 0 : Math.min(selStart, selEnd);
    mSelEnd = mGuess ? 0 : Math.max(selStart, selEnd);
    mComposingStart = mComposingEnd = -1;
  }

  /** Own edits are waiting for their report. */
  boolean hasPending() {
    dropOld(SystemClock.uptimeMillis());
    return mCount > 0;
  }

  /** The place in the ring of the first guessed edit that still waits; mCount when none does. */
  private int firstGuessed() {
    return (int) Math.max(0, Math.min(mCount, mGuessFrom - (mPushed - mCount)));
  }

  /**
   * The app reports a selection. True: it is the late result of one of the keyboard's own edits,
   * and later own edits still wait for their reports (typing ran ahead of the app). False: it is
   * the result of the newest own edit, which the engine handles as it always did (a paste or a
   * restore restarts suggestions on the word at the cursor), or something else put the selection
   * there.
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
        // A match with a guessed edit: the guess was right. With an edit before it: still a guess.
        if (mGuess && i >= firstGuessed()) mGuess = false;
        done(i + 1);
        return mCount > 0;
      }
    }
    final boolean moved = oldSelStart != newSelStart || oldSelEnd != newSelEnd;
    final int guessed = firstGuessed();
    if (mGuess && guessed < mCount && moved && newSelStart == newSelEnd) {
      final int at = (mFirst + guessed) % CAPACITY;
      if (mStarts[at] == mEnds[at]) {
        // The first report that matches nothing is the first guessed edit's: now every place
        // after it is known.
        shift(guessed, newSelStart - mStarts[at]);
        done(guessed + 1);
        mGuess = false;
        return mCount > 0;
      }
    }
    // Only the composing region changed: nothing moved, the waiting edits still wait.
    if (!moved && !(mGuess && mCount == 0)) return false;
    mCount = 0;
    mGuess = false;
    mSelStart = newSelStart;
    mSelEnd = newSelEnd;
    mComposingStart = candidatesStart;
    mComposingEnd = candidatesEnd;
    return false;
  }

  /**
   * The field was read and its selection is this, after every edit made so far (the app answers a
   * read after the edits sent before it). True: the field is where the edits lead; the reports of
   * those edits are on their way now or never come ({@link #dropRead} drops what is left of them).
   * False: something else moved the cursor; nothing waits any more.
   */
  boolean onRead(int selStart, int selEnd) {
    if (mGuess && selStart == selEnd && mSelStart == mSelEnd) {
      shift(firstGuessed(), selStart - mSelStart);
      mGuess = false;
    }
    if (mGuess || selStart != mSelStart || selEnd != mSelEnd) {
      forget();
      return false;
    }
    mReadBelow = mPushed;
    return true;
  }

  /** The edits that were in the field at the last read and still wait are never reported. */
  void dropRead() {
    while (mCount > 0 && mPushed - mCount < mReadBelow) done(1);
  }

  private void done(int edits) {
    mFirst = (mFirst + edits) % CAPACITY;
    mCount -= edits;
  }

  /** The waiting edits from place [from] of the ring on, and the cursor now, are [by] further on. */
  private void shift(int from, int by) {
    for (int i = from; i < mCount; i++) {
      final int at = (mFirst + i) % CAPACITY;
      mStarts[at] += by;
      mEnds[at] += by;
    }
    mSelStart += by;
    mSelEnd += by;
    if (hasComposing()) {
      mComposingStart += by;
      mComposingEnd += by;
    }
  }

  private void dropOld(long now) {
    while (mCount > 0 && now - mTimes[mFirst] > MAX_AGE_MS) done(1);
  }

  private void moved(int selStart, int selEnd) {
    // A guessed place may be before the guessed start of the field.
    mSelStart = mGuess ? selStart : Math.max(0, selStart);
    mSelEnd = Math.max(mSelStart, selEnd);
    if (mCount == CAPACITY) done(1);
    final int at = (mFirst + mCount) % CAPACITY;
    mStarts[at] = mSelStart;
    mEnds[at] = mSelEnd;
    mTimes[at] = SystemClock.uptimeMillis();
    mCount++;
    mPushed++;
  }

  /**
   * An edit whose result only the app knows (a key, a paste, the field's action). The edits before
   * it still wait for their reports; its own report says where the cursor is after it.
   */
  private void unknown() {
    if (!mGuess) mGuessFrom = mPushed;
    mGuess = true;
    mComposingStart = mComposingEnd = -1;
    moved(mSelEnd, mSelEnd);
  }

  /**
   * The cursor is about to be moved on the person's wish (a slide on the space bar, a cursor key):
   * no report after this is a late one of an earlier edit.
   */
  void forget() {
    mGuess = true;
    mCount = 0;
    mGuessFrom = mPushed;
  }

  /** The keyboard names the place itself: the guess and the edits that waited on it end. */
  private void placed(int selStart, int selEnd) {
    if (mGuess) mCount = 0;
    mGuess = false;
    moved(selStart, selEnd);
  }

  private boolean hasComposing() {
    return mComposingEnd > mComposingStart;
  }

  /**
   * The keyboard's last edits left a composing word that ends at [position], the cursor is there,
   * and no own edit waits for its report: a report of this place is the newest state of the field.
   */
  boolean composingEndsAt(int position) {
    return !mGuess
        && mCount == 0
        && hasComposing()
        && mComposingEnd == position
        && mSelStart == position
        && mSelEnd == position;
  }

  /** Text replaces the composing word, or else the selection. */
  private void text(@Nullable CharSequence text, int newCursorPosition, boolean composing) {
    if (text == null) {
      unknown();
      return;
    }
    final int start = hasComposing() ? mComposingStart : mSelStart;
    final int at =
        newCursorPosition > 0
            ? start + text.length() + newCursorPosition - 1
            : start + newCursorPosition;
    moved(at, at);
    final boolean word = composing && text.length() > 0;
    mComposingStart = word ? start : -1;
    mComposingEnd = word ? start + text.length() : -1;
  }

  private void deleted(int before) {
    if (before < 0) {
      unknown();
      return;
    }
    // As Android's own text fields do it: what is deleted lies before the composing word too.
    final int from = hasComposing() ? Math.min(mSelStart, mComposingStart) : mSelStart;
    final int gone = mGuess ? before : Math.min(before, from);
    if (hasComposing()) {
      mComposingStart -= gone;
      mComposingEnd -= gone;
    }
    moved(mSelStart - gone, mSelEnd - gone);
  }

  /** The delete key: the selection goes, or else one character before the cursor. */
  private void keyDeleted() {
    if (mSelStart != mSelEnd) {
      mComposingStart = mComposingEnd = -1;
      moved(mSelStart, mSelStart);
    } else if (mSelStart > 0 || mGuess) {
      if (hasComposing()) {
        final int gone = mSelStart - 1;
        if (gone < mComposingStart) mComposingStart--;
        if (gone < mComposingEnd) mComposingEnd--;
        if (!hasComposing()) mComposingStart = mComposingEnd = -1;
      }
      moved(mSelStart - 1, mSelStart - 1);
    }
  }

  @NonNull
  InputConnection wrap(@NonNull InputConnection target) {
    return new Connection(target);
  }

  /** The keyboard marks a composing word in the text, through the edit connection or past it. */
  void onComposingRegion(int start, int end) {
    mComposingStart = Math.min(start, end);
    mComposingEnd = Math.max(start, end);
  }

  /** A character written past the edit connection (the framework's own sendKeyChar). */
  void onChar() {
    // A key beside a composing word: the app decides.
    if (hasComposing()) unknown();
    else text(" ", 1, false);
  }

  /** A key is pressed in the field, through the edit connection or past it. */
  void onKeyDown(int keyCode) {
    switch (keyCode) {
      case KeyEvent.KEYCODE_DEL:
        keyDeleted();
        break;
      case KeyEvent.KEYCODE_DPAD_LEFT:
      case KeyEvent.KEYCODE_DPAD_RIGHT:
      case KeyEvent.KEYCODE_DPAD_UP:
      case KeyEvent.KEYCODE_DPAD_DOWN:
      case KeyEvent.KEYCODE_MOVE_HOME:
      case KeyEvent.KEYCODE_MOVE_END:
      case KeyEvent.KEYCODE_PAGE_UP:
      case KeyEvent.KEYCODE_PAGE_DOWN:
        forget();
        break;
      default:
        // A digit and a new line are one character. When the new line is the field's action
        // instead, the app's report matches nothing and is a move, as before.
        if (keyCode == KeyEvent.KEYCODE_ENTER
            || (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9)) onChar();
        else unknown(); // what the key does, the app decides
    }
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
      onComposingRegion(start, end);
      return super.setComposingRegion(start, end);
    }

    @Override
    public boolean setComposingRegion(int start, int end, @Nullable TextAttribute textAttribute) {
      onComposingRegion(start, end);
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
      if (start >= 0 && end >= 0) placed(Math.min(start, end), Math.max(start, end));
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
      if (start >= 0 && end >= 0) {
        final int from = Math.min(start, end);
        final int at =
            newCursorPosition > 0
                ? from + text.length() + newCursorPosition - 1
                : from + newCursorPosition;
        mComposingStart = mComposingEnd = -1;
        placed(at, at);
      } else {
        unknown();
      }
      return super.replaceText(start, end, text, newCursorPosition, textAttribute);
    }

    @Override
    public boolean sendKeyEvent(KeyEvent event) {
      if (event != null && event.getAction() == KeyEvent.ACTION_DOWN) onKeyDown(event.getKeyCode());
      return super.sendKeyEvent(event);
    }

    // What these do, the app decides (a paste, an undo, the field's action).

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
