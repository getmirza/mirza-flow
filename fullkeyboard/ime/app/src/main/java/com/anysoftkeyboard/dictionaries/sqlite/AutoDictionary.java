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

package com.anysoftkeyboard.dictionaries.sqlite;

import android.content.Context;
import com.anysoftkeyboard.base.utils.Logger;
import com.menny.android.anysoftkeyboard.AnyApplication;
import com.menny.android.anysoftkeyboard.R;
import io.reactivex.disposables.Disposable;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Stores new words temporarily until they are promoted to the user dictionary for longevity. Words
 * in the auto dictionary are used to determine if it's ok to accept a word that's not in the main
 * or user dictionary. Using a new word repeatedly will promote it to the user dictionary.
 */
public class AutoDictionary extends SQLiteUserDictionaryBase {

  protected static final String TAG = "ASKAutoDict";
  private final Disposable mPrefDisposable;
  private int mLearnWordThreshold;
  /**
   * Typings still short of promotion, in memory only (D1-R1): a word is written to storage only when it is promoted.
   * An unconfirmed token (a verification code typed in a plain field) therefore never reaches the disk. Bounded: the
   * least recently typed entries are dropped.
   *
   * <p>Kept for the whole process by locale (review item 1): the dictionary object is closed and built again when the
   * keyboard's field session ends, so per-instance counts would reset every time the field changes.
   */
  private static final int MAX_PENDING = 500;

  private static final Object sPendingLock = new Object();
  private static final Map<String, Map<String, Integer>> sPendingByLocale = new HashMap<>();
  private final String mPendingLocale;

  /** The pending counts of this locale; the caller holds [sPendingLock]. */
  private Map<String, Integer> pending() {
    return sPendingByLocale.computeIfAbsent(
        mPendingLocale,
        key ->
            new LinkedHashMap<String, Integer>(16, 0.75f, true) {
              @Override
              protected boolean removeEldestEntry(Map.Entry<String, Integer> eldest) {
                return size() > MAX_PENDING;
              }
            });
  }

  public AutoDictionary(Context context, String locale) {
    super("Auto", context, locale, null /* internal-only, no multi-instance or UI editor */);
    mPendingLocale = locale;
    // The file of earlier builds held unconfirmed words on disk (D1-R1); nothing reads it any more.
    context.deleteDatabase("auto_dict_2.db");
    mPrefDisposable =
        AnyApplication.prefs(context)
            .getString(
                R.string.settings_key_auto_dictionary_threshold,
                R.string.settings_default_auto_dictionary_add_threshold)
            .asObservable()
            .map(Integer::parseInt)
            .subscribe(value -> mLearnWordThreshold = value);
  }

  @Override
  protected WordsSQLiteConnection createStorage(String locale) {
    /*I've renamed the db filename, since the previous one was in an incompatible format*/
    return new WordsSQLiteConnection(mContext, "auto_dict_3.db", locale);
  }

  @Override
  public boolean isValidWord(CharSequence word) {
    return false; // words in the auto-dictionary are always invalid
  }

  @Override
  public boolean addWord(String word, int frequencyDelta) {
    synchronized (mResourceMonitor) {
      if (isClosed()) {
        return false;
      }
      final int length = word.length();
      // Don't add words if they're too long, too short, or user has decided not to learn
      // words:
      if (length < 2 || length > MAX_WORD_LENGTH || mLearnWordThreshold == -1) return false;
      synchronized (sPendingLock) {
        Map<String, Integer> pending = pending();
        Integer previous = pending.get(word);
        int freq = previous == null ? frequencyDelta : previous + frequencyDelta;
        if (freq >= mLearnWordThreshold) {
          // The word is promoted (the caller adds it to the user dictionary). The word itself is not logged.
          Logger.i(TAG, "Promoting a word to the user dictionary. It earned it.");
          pending.remove(word);
          // no need for this word in this dictionary any longer
          deleteWord(word);
          return true;
        } else {
          // not promoted yet: kept in memory only (D1-R1)
          pending.put(word, freq);
          return false;
        }
      }
    }
  }

  /** Forgets [word] as pending learning: its next typings start again from zero (D1-R3). */
  public void forgetWord(String word) {
    synchronized (mResourceMonitor) {
      synchronized (sPendingLock) {
        pending().remove(word);
      }
      if (!isClosed()) deleteWord(word);
    }
  }

  @Override
  protected void closeStorage() {
    mPrefDisposable.dispose();
    super.closeStorage();
  }
}
