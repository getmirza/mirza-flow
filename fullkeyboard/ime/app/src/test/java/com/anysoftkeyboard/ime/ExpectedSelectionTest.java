package com.anysoftkeyboard.ime;

import android.view.KeyEvent;
import android.view.inputmethod.InputConnection;
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner;
import java.util.Arrays;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mockito;

/** Mirza (spec س۲): which selection reports are the late answers to the keyboard's own edits. */
@RunWith(AnySoftKeyboardRobolectricTestRunner.class)
public class ExpectedSelectionTest {
  private final ExpectedSelection mUnderTest = new ExpectedSelection();
  private final InputConnection mConnection =
      mUnderTest.wrap(Mockito.mock(InputConnection.class));

  /** A report of a cursor that went from [from] to [to], no composing word told. */
  private boolean report(int from, int to) {
    return mUnderTest.onReport(from, from, to, to, -1, -1);
  }

  @Test
  public void testLateReportsAreOwnAndTheNewestIsNot() {
    mUnderTest.reset(0, 0);
    mConnection.setComposingText("a", 1);
    mConnection.setComposingText("ab", 1);
    mConnection.setComposingText("abc", 1);
    Assert.assertEquals(
        Arrays.asList(true, true, false), Arrays.asList(report(0, 1), report(1, 2), report(2, 3)));
    Assert.assertFalse("a tap is a move", report(3, 1));
  }

  @Test
  public void testDeleteKeyIsOneCharacterBackAndKeepsEarlierPlaces() {
    mUnderTest.reset(0, 0);
    mConnection.setComposingText("a", 1);
    mConnection.setComposingText("ab", 1);
    mConnection.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL));
    mConnection.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL));
    mConnection.setComposingText("ac", 1);
    Assert.assertEquals(
        Arrays.asList(true, true, true, false),
        Arrays.asList(report(0, 1), report(1, 2), report(2, 1), report(1, 2)));
  }

  @Test
  public void testLettersAfterAnEditOnlyTheAppKnowsAreStillOwn() {
    mUnderTest.reset(0, 0);
    mConnection.setComposingText("a", 1);
    mConnection.setComposingText("ab", 1);
    mConnection.finishComposingText();
    mConnection.performContextMenuAction(android.R.id.paste); // the app pastes 5 characters
    mConnection.setComposingText("c", 1);
    mConnection.setComposingText("cd", 1);
    Assert.assertEquals(
        Arrays.asList(true, true, true, true, false),
        Arrays.asList(report(0, 1), report(1, 2), report(2, 7), report(7, 8), report(8, 9)));
  }

  @Test
  public void testAFieldThatDoesNotSayItsCursorIsPlacedByTheFirstReport() {
    mUnderTest.reset(-1, -1);
    mConnection.setComposingText("a", 1);
    mConnection.setComposingText("ab", 1);
    mConnection.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL));
    mConnection.setComposingText("ac", 1);
    Assert.assertEquals(
        Arrays.asList(true, true, true, false),
        Arrays.asList(report(10, 11), report(11, 12), report(12, 11), report(11, 12)));
  }

  @Test
  public void testEditsTheAppNeverReportedAreDroppedAfterAReadOfTheField() {
    mUnderTest.reset(3, 3);
    mConnection.setComposingText("a", 1); // 4
    mConnection.setComposingText("ab", 1); // 5
    mConnection.setComposingText("abc", 1); // 6
    mConnection.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL)); // 5
    mConnection.setComposingText("abc", 1); // 6
    Assert.assertTrue("one report for all: the oldest equal place, two still wait", report(5, 6));
    Assert.assertTrue(mUnderTest.hasPending());
    Assert.assertTrue("the field is where the edits lead", mUnderTest.onRead(6, 6));
    mConnection.setComposingText("abcd", 1); // 7, typed after the read
    mUnderTest.dropRead();
    Assert.assertTrue("the edit after the read still waits", mUnderTest.hasPending());
    Assert.assertFalse("a tap on a place a dropped edit passed is a move", report(7, 5));
  }

  @Test
  public void testAReadThatFindsTheCursorElsewhereForgetsTheWaitingEdits() {
    mUnderTest.reset(3, 3);
    mConnection.setComposingText("a", 1);
    mConnection.setComposingText("ab", 1);
    Assert.assertFalse(mUnderTest.onRead(9, 9));
    Assert.assertFalse(mUnderTest.hasPending());
  }
}
