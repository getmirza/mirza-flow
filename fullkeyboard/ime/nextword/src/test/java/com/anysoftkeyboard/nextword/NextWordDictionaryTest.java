package com.anysoftkeyboard.nextword;

import static androidx.test.core.app.ApplicationProvider.getApplicationContext;

import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner;
import java.util.Iterator;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AnySoftKeyboardRobolectricTestRunner.class)
public class NextWordDictionaryTest {
  private NextWordDictionary mNextWordDictionaryUnderTest;

  private static void assertHasNextWordsForWord(
      NextWordDictionary nextWordDictionaryUnderTest, String word, String... expectedNextWords)
      throws Exception {
    assertHasNextWordsForWord(true, nextWordDictionaryUnderTest, word, expectedNextWords);
  }

  private static void assertHasNextWordsForWord(
      boolean withNotify,
      NextWordDictionary nextWordDictionaryUnderTest,
      String word,
      String... expectedNextWords)
      throws Exception {
    if (withNotify) nextWordDictionaryUnderTest.notifyNextTypedWord(word);

    Iterator<String> nextWordsIterator =
        nextWordDictionaryUnderTest.getNextWords(word, 8, 0).iterator();
    for (String expectedNextWord : expectedNextWords) {
      Assert.assertTrue(nextWordsIterator.hasNext());
      Assert.assertEquals(expectedNextWord, nextWordsIterator.next());
    }
    Assert.assertFalse(nextWordsIterator.hasNext());
  }

  @Before
  public void setup() {
    mNextWordDictionaryUnderTest = new NextWordDictionary(getApplicationContext(), "en");
  }

  @Test
  public void testLoadEmpty() throws Exception {
    mNextWordDictionaryUnderTest.load();

    Assert.assertEquals(0, mNextWordDictionaryUnderTest.dumpDictionaryStatistics().firstWordCount);
    Assert.assertEquals(0, mNextWordDictionaryUnderTest.dumpDictionaryStatistics().secondWordCount);

    mNextWordDictionaryUnderTest.close();
  }

  @Test
  public void testLyrics() throws Exception {
    mNextWordDictionaryUnderTest.load();

    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "hello");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "is");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "it");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "me");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "you");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "looking");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "for");

    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "hello", "is");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "is", "it");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "it", "me");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "me", "you");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "you", "looking");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "looking", "for");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "for", "hello");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "bye");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "for", "hello", "bye");

    Assert.assertEquals(8, mNextWordDictionaryUnderTest.dumpDictionaryStatistics().firstWordCount);
    Assert.assertEquals(9, mNextWordDictionaryUnderTest.dumpDictionaryStatistics().secondWordCount);

    mNextWordDictionaryUnderTest.close();
  }

  @Test
  public void testResetSentence() throws Exception {
    mNextWordDictionaryUnderTest.load();

    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "hello");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "menny");
    mNextWordDictionaryUnderTest.resetSentence();
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "hello", "menny");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "menny");

    mNextWordDictionaryUnderTest.close();
  }

  @Test
  public void testLoadAgain() throws Exception {
    mNextWordDictionaryUnderTest.load();

    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "hello");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "menny");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "hello", "menny");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "menny", "hello");

    Assert.assertEquals(2, mNextWordDictionaryUnderTest.dumpDictionaryStatistics().firstWordCount);
    Assert.assertEquals(2, mNextWordDictionaryUnderTest.dumpDictionaryStatistics().secondWordCount);

    mNextWordDictionaryUnderTest.close();
    mNextWordDictionaryUnderTest = null;

    NextWordDictionary loadedDictionary = new NextWordDictionary(getApplicationContext(), "en");
    loadedDictionary.load();

    assertHasNextWordsForWord(loadedDictionary, "hello", "menny");
    assertHasNextWordsForWord(loadedDictionary, "menny", "hello");

    Assert.assertEquals(2, loadedDictionary.dumpDictionaryStatistics().firstWordCount);
    Assert.assertEquals(2, loadedDictionary.dumpDictionaryStatistics().secondWordCount);

    loadedDictionary.close();
  }

  @Test
  public void testClearData() throws Exception {
    mNextWordDictionaryUnderTest.load();

    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "hello");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "menny");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "hello", "menny");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "menny", "hello");
    mNextWordDictionaryUnderTest.clearData();
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "hello");
    assertHasNextWordsForWord(mNextWordDictionaryUnderTest, "menny");

    mNextWordDictionaryUnderTest.close();
  }

  @Test
  public void testDoesNotLearnIfNotNotifying() throws Exception {
    mNextWordDictionaryUnderTest.load();

    assertHasNextWordsForWord(false, mNextWordDictionaryUnderTest, "hello");
    assertHasNextWordsForWord(false, mNextWordDictionaryUnderTest, "menny");
    assertHasNextWordsForWord(false, mNextWordDictionaryUnderTest, "hello");
    assertHasNextWordsForWord(false, mNextWordDictionaryUnderTest, "menny");
  }

  /** Mirza D1-R3: a word deleted in Settings loses its next-word pairs, as first word and as next word. */
  @Test
  public void testForgetWordRemovesItsPairsOnDiskAndInTheRunningKeyboard() throws Exception {
    NextWordDictionary saved = new NextWordDictionary(getApplicationContext(), "fa");
    saved.load();
    for (String w : new String[] {"hello", "secret", "you", "hello", "secret", "hello", "you"}) {
      saved.notifyNextTypedWord(w);
    }
    saved.close();
    // The keyboard is running (its own copy in memory) when the settings screen forgets the word.
    NextWordDictionary running = new NextWordDictionary(getApplicationContext(), "fa");
    running.load();
    NextWordDictionary.forgetEverywhere(getApplicationContext(), "fa", "secret");
    assertHasNextWordsForWord(false, running, "hello", "you");
    assertHasNextWordsForWord(false, running, "secret");
    // The running keyboard closes later and writes its copy; a restart reads no pair with the word.
    running.close();
    NextWordDictionary restarted = new NextWordDictionary(getApplicationContext(), "fa");
    restarted.load();
    assertHasNextWordsForWord(false, restarted, "hello", "you");
    assertHasNextWordsForWord(false, restarted, "secret");
    assertHasNextWordsForWord(false, restarted, "you", "hello");
    restarted.close();
  }

  /** Mirza D1-R3: forgetting with no keyboard running fixes the stored file. */
  @Test
  public void testForgetWordWithNoKeyboardRunning() throws Exception {
    NextWordDictionary saved = new NextWordDictionary(getApplicationContext(), "fa");
    saved.load();
    for (String w : new String[] {"a", "secret", "b", "secret"}) saved.notifyNextTypedWord(w);
    saved.close();
    NextWordDictionary.forgetEverywhere(getApplicationContext(), "fa", "secret");
    NextWordDictionary restarted = new NextWordDictionary(getApplicationContext(), "fa");
    restarted.load();
    assertHasNextWordsForWord(false, restarted, "a");
    assertHasNextWordsForWord(false, restarted, "b");
    assertHasNextWordsForWord(false, restarted, "secret");
    restarted.close();
  }

  /** Mirza D1b review 1, F3: a file that cannot be read is left as it is by a forget and by a close. */
  @Test
  public void testAFileThatCannotBeReadIsNotOverwritten() throws Exception {
    byte[] unknownVersion = {2, 5, 'h', 'e', 'l', 'l', 'o', 1, 3, 'y', 'o', 'u'};
    try (java.io.OutputStream out =
        getApplicationContext().openFileOutput("next_words_fa.txt", android.content.Context.MODE_PRIVATE)) {
      out.write(unknownVersion);
    }
    NextWordDictionary.forgetEverywhere(getApplicationContext(), "fa", "you");
    Assert.assertArrayEquals("forget", unknownVersion, readFile("next_words_fa.txt"));
    NextWordDictionary running = new NextWordDictionary(getApplicationContext(), "fa");
    running.load();
    running.notifyNextTypedWord("a");
    running.notifyNextTypedWord("b");
    running.close();
    Assert.assertArrayEquals("close", unknownVersion, readFile("next_words_fa.txt"));
  }

  /**
   * Mirza D1b review 1, F3, F6: a forget that runs while the keyboard types and closes never leaves the word on
   * disk, and typing never fails while the file is written.
   */
  @Test
  public void testAForgetRacingWithTypingAndCloseNeverBringsTheWordBack() throws Exception {
    for (int round = 0; round < 40; round++) {
      final NextWordDictionary running = new NextWordDictionary(getApplicationContext(), "fa");
      running.load();
      for (String w : new String[] {"hello", "secret", "you", "secret", "hello"}) running.notifyNextTypedWord(w);
      final java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
      final java.util.concurrent.atomic.AtomicReference<Throwable> failure =
          new java.util.concurrent.atomic.AtomicReference<>();
      Thread typing =
          new Thread(
              () -> {
                try {
                  go.await();
                  for (int i = 0; i < 300; i++) {
                    running.notifyNextTypedWord(i % 2 == 0 ? "hello" : "you");
                    for (String ignored : running.getNextWords("hello", 8, 0)) {}
                  }
                } catch (Throwable t) {
                  failure.set(t);
                }
              });
      Thread closing =
          new Thread(
              () -> {
                try {
                  go.await();
                  for (int i = 0; i < 5; i++) running.close();
                } catch (Throwable t) {
                  failure.set(t);
                }
              });
      typing.start();
      closing.start();
      go.countDown();
      NextWordDictionary.forgetEverywhere(getApplicationContext(), "fa", "secret");
      typing.join();
      closing.join();
      Assert.assertNull("round " + round + ": " + failure.get(), failure.get());
      NextWordDictionary restarted = new NextWordDictionary(getApplicationContext(), "fa");
      restarted.load();
      for (String w : new String[] {"hello", "you", "secret"}) {
        for (String next : restarted.getNextWords(w, 8, 0)) {
          Assert.assertNotEquals("round " + round + ", after " + w, "secret", next);
        }
      }
      Assert.assertFalse("round " + round, restarted.getNextWords("secret", 8, 0).iterator().hasNext());
    }
  }

  private static byte[] readFile(String name) throws Exception {
    try (java.io.InputStream in = getApplicationContext().openFileInput(name)) {
      java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
      byte[] b = new byte[256];
      int n;
      while ((n = in.read(b)) > 0) out.write(b, 0, n);
      return out.toByteArray();
    }
  }
}
