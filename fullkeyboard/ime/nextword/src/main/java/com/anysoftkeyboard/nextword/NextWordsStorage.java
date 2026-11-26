package com.anysoftkeyboard.nextword;

import android.content.Context;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class NextWordsStorage {

  private static final String TAG = "NextWordsStorage";
  private final Context mContext;
  private final String mNextWordsStorageFilename;

  public NextWordsStorage(@NonNull Context context, @NonNull String locale) {
    mContext = context;
    mNextWordsStorageFilename = "next_words_" + locale + ".txt";
  }

  @NonNull
  public Iterable<NextWordsContainer> loadStoredNextWords() {
    List<NextWordsContainer> stored = readStoredNextWords();
    return stored == null ? Collections.<NextWordsContainer>emptyList() : stored;
  }

  /**
   * Mirza (D1b review 1, F3): the stored pairs; empty when there is no file yet (or it is empty), null when the file
   * is there but cannot be read (an I/O error or an unknown version), so a caller can leave it as it is.
   */
  @Nullable
  public List<NextWordsContainer> readStoredNextWords() {
    try (final FileInputStream inputStream = mContext.openFileInput(mNextWordsStorageFilename)) {
      final int version = inputStream.read();
      if (version < 1) {
        Log.w(TAG, "No version in file " + mNextWordsStorageFilename + " (empty)");
        return new ArrayList<>();
      }
      final NextWordsFileParser parser;
      switch (version) {
        case 1:
          parser = new NextWordsFileParserV1();
          break;
        default:
          Log.w(TAG, String.format("Version %d is not supported!", version));
          return null;
      }
      List<NextWordsContainer> out = new ArrayList<>();
      for (NextWordsContainer c : parser.loadStoredNextWords(inputStream)) out.add(c);
      return out;
    } catch (FileNotFoundException e) {
      Log.w(
          TAG,
          String.format(
              "Failed to find %s. Maybe it's just the first time.", mNextWordsStorageFilename));
      return new ArrayList<>();
    } catch (IOException e) {
      Log.w(TAG, e);
      Log.w(TAG, String.format("Failed to read %s.", mNextWordsStorageFilename));
      return null;
    }
  }

  /** Mirza (D1b review 1, F6): the file's bytes for [nextWords], built in memory (no file I/O). */
  @NonNull
  public static byte[] encode(@NonNull Iterable<NextWordsContainer> nextWords) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try {
      new NextWordsFileParserV1().storeNextWords(nextWords, out);
    } catch (IOException e) {
      throw new IllegalStateException("in-memory stream", e);
    }
    return out.toByteArray();
  }

  public void storeNextWords(@NonNull Iterable<NextWordsContainer> nextWords) {
    storeEncoded(encode(nextWords));
  }

  /** Writes bytes made by [encode]. */
  public void storeEncoded(@NonNull byte[] encoded) {
    FileOutputStream outputStream = null;
    try {
      Log.d(TAG, "Storing next-words into " + mNextWordsStorageFilename);
      outputStream = mContext.openFileOutput(mNextWordsStorageFilename, Context.MODE_PRIVATE);
      outputStream.write(encoded);
      outputStream.flush();
    } catch (IOException e) {
      Log.w(TAG, e);
      Log.w(TAG, String.format("Failed to store to %s. Deleting", mNextWordsStorageFilename));
      mContext.deleteFile(mNextWordsStorageFilename);
    } catch (NullPointerException npe) {
      // related to https://github.com/AnySoftKeyboard/AnySoftKeyboard/issues/528
      // after reading
      // http://stackoverflow.com/questions/10259421/nullpointerexception-at-openfileoutput-in-activity
      // and
      // https://github.com/android/platform_frameworks_base/blob/android-sdk-4.0.3_r1/core/java/android/app/ContextImpl.java#L614
      // I'm guessing that there is not much I can do here :(
      Log.w(TAG, npe);
      Log.w(TAG, String.format("Failed to store to %s with an NPE.", mNextWordsStorageFilename));
    } finally {
      if (outputStream != null)
        try {
          outputStream.close();
        } catch (IOException e) {
          Log.w(TAG, "Failed to close output stream while in finally.", e);
        }
    }
  }
}
