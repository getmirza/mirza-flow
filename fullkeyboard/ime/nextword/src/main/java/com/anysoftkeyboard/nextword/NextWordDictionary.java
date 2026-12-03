package com.anysoftkeyboard.nextword;

import android.content.Context;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.collection.ArrayMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.Set;
import java.util.WeakHashMap;

public class NextWordDictionary implements NextWordSuggestions {
  private static final String TAG = "NextWordDictionary";

  private static final Random msRandom = new Random();

  private static final int MAX_NEXT_SUGGESTIONS = 8;
  private static final int MAX_NEXT_WORD_CONTAINERS = 900;

  /**
   * Mirza (D1-R3): every open dictionary of the process, so a word deleted in Settings is also forgotten by the
   * running keyboard's copy, which would otherwise write it back when it closes.
   */
  private static final Set<NextWordDictionary> msOpen =
      Collections.newSetFromMap(new WeakHashMap<NextWordDictionary, Boolean>());

  private final NextWordsStorage mStorage;
  private final String mLocale;

  private String mPreviousWord = null;

  private final ArrayMap<String, NextWordsContainer> mNextWordMap = new ArrayMap<>();

  private final String[] mReusableNextWordsResponse = new String[MAX_NEXT_SUGGESTIONS];
  private final SimpleIterable mReusableNextWordsIterable;

  public NextWordDictionary(Context context, String locale) {
    mStorage = new NextWordsStorage(context, locale);
    mLocale = locale;
    mReusableNextWordsIterable = new SimpleIterable(mReusableNextWordsResponse);
    synchronized (msOpen) {
      msOpen.add(this);
    }
  }

  /**
   * Mirza (D1b review 1, F3): one lock for the stored files of the process. {@link #load}, {@link #close} and
   * {@link #forgetEverywhere} take it around their whole read or write, so a forget cannot be undone by a close that
   * read the pairs before it, and two writes never mix in one file. Key-path calls ({@link #getNextWords},
   * {@link #notifyNextTypedWord}) never take it: they take only the dictionary's own lock, which is held for
   * in-memory work only (F6). Order: this lock first, then a dictionary's.
   */
  private static final Object msFileLock = new Object();

  /** True when the stored file could not be read: [close] then keeps the file instead of overwriting it. */
  private boolean mReadFailed = false;

  /**
   * Mirza (D1-R3): forgets [word] in every pair, as the first word and as the next word, in each open dictionary of
   * [locale] and in the stored file. Off the main thread (it reads and writes the file). When the file cannot be
   * read it is left as it is (F3: a failed read must not store an empty list).
   */
  public static void forgetEverywhere(Context context, String locale, String word) {
    synchronized (msFileLock) {
      List<NextWordDictionary> open = new ArrayList<>();
      synchronized (msOpen) {
        for (NextWordDictionary d : msOpen) if (d.mLocale.equals(locale)) open.add(d);
      }
      for (NextWordDictionary d : open) d.forgetWord(word);
      NextWordsStorage storage = new NextWordsStorage(context, locale);
      List<NextWordsContainer> stored = storage.readStoredNextWords();
      if (stored == null) {
        Log.w(TAG, "forgetEverywhere: the stored next words could not be read; the file is left as it is");
        return;
      }
      List<NextWordsContainer> kept = new ArrayList<>();
      for (NextWordsContainer container : stored) {
        if (container.word.equals(word)) continue;
        container.removeNextWord(word);
        if (!container.isEmpty()) kept.add(container);
      }
      storage.storeNextWords(kept);
    }
  }

  /** Mirza (D1-R3): forgets [word] in this dictionary's pairs (memory; written by [close]). */
  public synchronized void forgetWord(@NonNull String word) {
    mNextWordMap.remove(word);
    for (int i = mNextWordMap.size() - 1; i >= 0; i--) {
      NextWordsContainer container = mNextWordMap.valueAt(i);
      if (container.removeNextWord(word) && container.isEmpty()) mNextWordMap.removeAt(i);
    }
    if (word.equals(mPreviousWord)) mPreviousWord = null;
  }

  @Override
  public synchronized void notifyNextTypedWord(@NonNull String currentWord) {
    if (mPreviousWord != null) {
      NextWordsContainer previousSet = mNextWordMap.get(mPreviousWord);
      if (previousSet == null) {
        if (mNextWordMap.size() > MAX_NEXT_WORD_CONTAINERS) {
          String randomWordToDelete = mNextWordMap.keyAt(msRandom.nextInt(mNextWordMap.size()));
          mNextWordMap.remove(randomWordToDelete);
        }
        previousSet = new NextWordsContainer(mPreviousWord);
        mNextWordMap.put(mPreviousWord, previousSet);
      }

      previousSet.markWordAsUsed(currentWord);
    }

    mPreviousWord = currentWord;
  }

  @Override
  @NonNull
  public synchronized Iterable<String> getNextWords(
      @NonNull String currentWord, int maxResults, final int minWordUsage) {
    maxResults = Math.min(MAX_NEXT_SUGGESTIONS, maxResults);

    // secondly, get a list of suggestions
    NextWordsContainer nextSet = mNextWordMap.get(currentWord);
    int suggestionsCount = 0;
    if (nextSet != null) {
      for (NextWord nextWord : nextSet.getNextWordSuggestions()) {
        if (nextWord.getUsedCount() < minWordUsage) continue;

        mReusableNextWordsResponse[suggestionsCount] = nextWord.nextWord;
        suggestionsCount++;
        if (suggestionsCount == maxResults) break;
      }
    }

    mReusableNextWordsIterable.setArraySize(suggestionsCount);
    return mReusableNextWordsIterable;
  }

  /**
   * Writes the pairs. Mirza (D1b review 1, F3, F6): the pairs are encoded under this dictionary's lock (memory
   * only) and written under the file lock; nothing is written when the file could not be read at [load].
   */
  public void close() {
    synchronized (msFileLock) {
      final byte[] encoded;
      synchronized (this) {
        if (mReadFailed) {
          Log.w(TAG, "close: the stored next words could not be read at load; the file is left as it is");
          return;
        }
        encoded = NextWordsStorage.encode(mNextWordMap.values());
      }
      mStorage.storeEncoded(encoded);
    }
  }

  /** Reads the pairs (file lock, outside this dictionary's lock) and adds them (this dictionary's lock). */
  public void load() {
    synchronized (msFileLock) {
      List<NextWordsContainer> stored = mStorage.readStoredNextWords();
      synchronized (this) {
        mReadFailed = stored == null;
        if (stored == null) return;
        for (NextWordsContainer container : stored) {
          if (BuildConfig.DEBUG) Log.d(TAG, "Loaded " + container);
          mNextWordMap.put(container.word, container);
        }
      }
    }
  }

  @Override
  public synchronized void resetSentence() {
    mPreviousWord = null;
  }

  public NextWordStatistics dumpDictionaryStatistics() {
    int firstWordCount = 0;
    int secondWordCount = 0;

    for (Map.Entry<String, NextWordsContainer> entry : mNextWordMap.entrySet()) {
      firstWordCount++;
      secondWordCount += entry.getValue().getNextWordSuggestions().size();
    }

    return new NextWordStatistics(firstWordCount, secondWordCount);
  }

  public synchronized void clearData() {
    resetSentence();
    mNextWordMap.clear();
    mReadFailed = false; // a clear is written on close, even over a file that could not be read
  }

  private static class SimpleIterable implements Iterable<String> {
    private final String[] mStrings;
    private int mLength;

    public SimpleIterable(String[] strings) {
      mStrings = strings;
      mLength = 0;
    }

    void setArraySize(int arraySize) {
      mLength = arraySize;
    }

    @Override
    public Iterator<String> iterator() {

      return new Iterator<String>() {
        private int mIndex = 0;

        @Override
        public boolean hasNext() {
          return mIndex < mLength;
        }

        @Override
        public String next() {
          if (!hasNext()) throw new NoSuchElementException();
          return mStrings[mIndex++];
        }

        @Override
        public void remove() {
          throw new UnsupportedOperationException("Not supporting remove right now");
        }
      };
    }
  }
}
