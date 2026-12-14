package com.anysoftkeyboard.mirza;

import android.os.SystemClock;
import androidx.annotation.Nullable;
import com.anysoftkeyboard.keyboards.Keyboard;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Mirza's on-device diagnostic log of the keys (owner, 14 Dec 2026; cards 120 and 105): wrong-key typing, a stuck
 * long-press popup, a hide button that fails. A ring of the last {@link #CAPACITY} events in preallocated arrays: an
 * engine hook costs one call and a few array writes on the main thread; the file is written on a background thread.
 *
 * <p>Never held: typed text, which letter, digit or sign a key typed (only its class), suggestions, swipe paths, the
 * app's package. A function key (space, enter, delete, shift, page keys) is kept by its code. Nothing is recorded while
 * {@link #gate} is off (the «ثبت گزارش عیب‌یابی» switch) or while {@link #sPaused} (a sensitive field or private mode,
 * set by the keyboard service). Nothing leaves the phone from here: the person sends a report from the app.
 */
public final class MirzaDiag {
  public static final int CAPACITY = 2000;

  // Event types (index into TYPE_NAMES).
  public static final int KEY = 0;
  public static final int POPUP_OPEN = 1;
  public static final int POPUP_CLOSE = 2;
  public static final int PREVIEW_SHOW = 3;
  public static final int PREVIEW_HIDE = 4;
  public static final int BACK_ON = 5;
  public static final int BACK_OFF = 6;
  public static final int HIDE = 7;
  public static final int WINDOW = 8;
  public static final int LAYER = 9;
  public static final int LANG = 10;
  public static final int VOICE = 11;
  public static final int POWER = 12;
  public static final String[] TYPE_NAMES = {
    "key", "popup_open", "popup_close", "preview_show", "preview_hide", "back_on", "back_off", "hide",
    "window", "layer", "lang", "voice", "power"
  };

  // Key classes.
  public static final int NONE = 0;
  public static final int LETTER = 1;
  public static final int DIGIT = 2;
  public static final int SIGN = 3;
  public static final int FUNCTION = 4;
  public static final String[] CLASS_NAMES = {"none", "letter", "digit", "sign", "function"};

  // Layers.
  public static final int LETTERS = 0;
  public static final int SYMBOLS = 1;
  public static final int SHIFT_ON = 2;
  public static final int SHIFT_OFF = 3;
  public static final int SHIFT_LOCK = 4;
  public static final String[] LAYER_NAMES = {"letters", "symbols", "shift_on", "shift_off", "shift_lock"};

  // Back handlers.
  public static final int BACK_CLOSE_CALLBACK = 0;
  public static final int BACK_DISMISS_ANIMATION = 1;
  public static final String[] BACK_NAMES = {"close_callback", "dismiss_animation"};

  // Hide button: where the press came from and what happened.
  public static final int SRC_KEY = 0;
  public static final int SRC_GESTURE = 1;
  public static final String[] SRC_NAMES = {"key", "gesture"};
  public static final int HIDE_NOT_SHOWN = 0;
  public static final int HIDE_CLOSED_OTHER = 1;
  public static final int HIDE_REQUESTED = 2;
  public static final String[] HIDE_NAMES = {"not_shown", "closed_other", "hide_requested"};

  /** Key flags: the touched and entered keys differ; a long-press popup was open. */
  public static final int FLAG_DIFF = 1;

  public static final int FLAG_IN_POPUP = 2;

  /** Recording is allowed (the diagnostic-log switch). Set by the Mirza app; null records nothing. */
  public interface Gate {
    boolean on();
  }

  @Nullable public static volatile Gate gate;

  /** A sensitive field or private mode: nothing is recorded (set by the keyboard service). */
  public static volatile boolean sPaused;

  private static final int INTS = 5;
  private static final int FLOATS = 6;
  private static final int MAX_LAYOUTS = 32;
  private static final int FLUSH_EVERY = 250;
  private static final int FILE_VERSION = 1;

  private static final int[] sType = new int[CAPACITY];
  private static final long[] sTime = new long[CAPACITY];
  private static final int[] sInts = new int[CAPACITY * INTS];
  private static final float[] sFloats = new float[CAPACITY * FLOATS];
  private static final String[] sLayouts = new String[MAX_LAYOUTS];
  private static int sLayoutCount;
  private static int sHead; // the next slot to write
  private static int sCount;
  private static long sTotal; // events ever written, overwritten ones included

  // Current state (the last value recorded, so a repeat is not recorded twice).
  private static int sLayout = -1;
  private static int sAlphabetLayout = -1;
  private static int sOpenPopups;
  private static int sPreviews;
  private static int sVoice = -1;
  private static int sPower = -1;
  private static final float[] sPressure = new float[8];
  private static final float[] sSize = new float[8];
  private static final Keyboard.Key[] sDownKey = new Keyboard.Key[8];
  private static final int[] sDownX = new int[8];
  private static final int[] sDownY = new int[8];
  private static final long[] sDownTime = new long[8];
  private static final boolean[] sDownArmed = new boolean[8];

  @Nullable private static volatile File sFile;
  private static final ExecutorService sIo =
      Executors.newSingleThreadExecutor(
          r -> {
            Thread t = new Thread(r, "mirza-diag");
            t.setDaemon(true);
            return t;
          });
  private static final Runnable sFlush = MirzaDiag::flushNow;

  private MirzaDiag() {}

  private static boolean recording() {
    final Gate g = gate;
    return g != null && !sPaused && g.on();
  }

  /** Where the ring is kept between runs; reads what is there on the background thread. */
  public static void install(File file) {
    sFile = file;
    sIo.execute(() -> load(file));
  }

  // ---- Engine hooks (main thread, constant time) ----------------------------------------------

  /** A finger went down on the keys' view: its pressure and touch size, kept for that pointer's key event. */
  public static void touch(int pointerId, float pressure, float size) {
    final int i = pointerId & 7;
    sPressure[i] = pressure;
    sSize[i] = size;
  }

  /** A finger went down at ([x], [y]) on [touched] (null: on no key). Its key event follows on [entered]. */
  public static void down(int pointerId, @Nullable Keyboard.Key touched, int x, int y, long time) {
    final int i = pointerId & 7;
    sDownKey[i] = touched;
    sDownX[i] = x;
    sDownY[i] = y;
    sDownTime[i] = time;
    sDownArmed[i] = true;
  }

  /**
   * The key [entered] was sent for the pointer's last down (once per down: a held key's repeats are not events). Kept:
   * both keys' classes and whether they differ, the down point from the centre of the touched key (the entered one
   * when none was touched) in px and as a fraction of its size, pressure, touch size, hold time. Only a function key's
   * code is kept; a character key keeps its class only.
   */
  public static synchronized void entered(int pointerId, Keyboard.Key entered, long time) {
    final int p = pointerId & 7;
    if (!sDownArmed[p]) return;
    sDownArmed[p] = false;
    final Keyboard.Key touched = sDownKey[p];
    sDownKey[p] = null;
    if (!recording()) return;
    final Keyboard.Key ref = touched != null ? touched : entered;
    final int dx = sDownX[p] - Keyboard.Key.getCenterX(ref);
    final int dy = sDownY[p] - Keyboard.Key.getCenterY(ref);
    final int tc = classOf(touched);
    final int ec = classOf(entered);
    final int flags = (touched != entered ? FLAG_DIFF : 0) | (sOpenPopups > 0 ? FLAG_IN_POPUP : 0);
    final int s = begin(KEY, SystemClock.uptimeMillis());
    final int i = s * INTS;
    final int f = s * FLOATS;
    sInts[i] = tc | (ec << 4) | (flags << 8);
    sInts[i + 1] = tc == FUNCTION ? touched.getPrimaryCode() : 0;
    sInts[i + 2] = ec == FUNCTION ? entered.getPrimaryCode() : 0;
    sInts[i + 3] = sLayout;
    sInts[i + 4] = time < 0 ? 0 : (int) Math.max(0, Math.min(time - sDownTime[p], Integer.MAX_VALUE));
    sFloats[f] = dx;
    sFloats[f + 1] = dy;
    sFloats[f + 2] = ref.width > 0 ? (float) dx / ref.width : 0f;
    sFloats[f + 3] = ref.height > 0 ? (float) dy / ref.height : 0f;
    sFloats[f + 4] = sPressure[p];
    sFloats[f + 5] = sSize[p];
    end();
  }

  /** The long-press popup opened or closed; [showing] is its window's state after the call. */
  public static synchronized void popup(boolean open, boolean showing) {
    sOpenPopups = Math.max(0, sOpenPopups + (open ? 1 : -1));
    state(open ? POPUP_OPEN : POPUP_CLOSE, sOpenPopups, showing ? 1 : 0, 0);
  }

  /** A key preview bubble appeared or went; [shown] is how many are on screen after it. */
  public static synchronized void preview(boolean show, int shown) {
    sPreviews = shown;
    state(show ? PREVIEW_SHOW : PREVIEW_HIDE, shown, 0, 0);
  }

  /** A Back handler of the keyboard's window was registered or removed ([which]: BACK_*). */
  public static synchronized void back(boolean on, int which, boolean dialog, boolean popupShowing) {
    state(on ? BACK_ON : BACK_OFF, which, dialog ? 1 : 0, popupShowing ? 1 : 0);
  }

  /** The hide (Back) button: [source] SRC_*, [result] HIDE_*. */
  public static synchronized void hide(int source, int result) {
    state(HIDE, source, result, sOpenPopups);
  }

  /** The keyboard's window was shown or hidden. Hidden: the ring is written to the file. */
  public static void window(boolean shown) {
    synchronized (MirzaDiag.class) {
      state(WINDOW, shown ? 1 : 0, sOpenPopups, sPreviews);
    }
    if (!shown) flushAsync();
  }

  /** The main keys' view got a keyboard: a page change (LAYER) and, for a letters page of another name, a language. */
  public static synchronized void layout(@Nullable CharSequence name, boolean alphabet) {
    if (!recording()) return;
    final int id = layoutId(name == null ? "" : name.toString());
    if (id == sLayout) return;
    sLayout = id;
    state(LAYER, alphabet ? LETTERS : SYMBOLS, id, 0);
    if (alphabet && id != sAlphabetLayout) {
      if (sAlphabetLayout >= 0) state(LANG, id, 0, 0);
      sAlphabetLayout = id;
    }
  }

  /** Shift changed on the main keys' view ([layer]: SHIFT_ON, SHIFT_OFF, SHIFT_LOCK). */
  public static synchronized void shift(int layer) {
    state(LAYER, layer, sLayout, 0);
  }

  public static synchronized void voice(boolean on) {
    if ((on ? 1 : 0) == sVoice) return;
    if (!recording()) return;
    sVoice = on ? 1 : 0;
    state(VOICE, sVoice, 0, 0);
  }

  public static synchronized void power(boolean on) {
    if ((on ? 1 : 0) == sPower) return;
    if (!recording()) return;
    sPower = on ? 1 : 0;
    state(POWER, sPower, 0, 0);
  }

  // ---- Classes ------------------------------------------------------------------------------

  /** The class of a key by its primary code; a key that types a text (".com") is a sign. */
  public static int classOf(@Nullable Keyboard.Key key) {
    if (key == null) return NONE;
    return classOf(key.getPrimaryCode(), key.text != null || key.typedText != null);
  }

  public static int classOf(int code, boolean typesText) {
    if (typesText) return SIGN;
    if (code <= 0 || code == 32 || code == 10 || code == 9) return FUNCTION;
    if (Character.isLetter(code)) return LETTER;
    if (Character.isDigit(code)) return DIGIT;
    return SIGN;
  }

  // ---- Ring --------------------------------------------------------------------------------

  private static void state(int type, int a, int b, int c) {
    if (!recording()) return;
    final int s = begin(type, SystemClock.uptimeMillis());
    final int i = s * INTS;
    sInts[i] = a;
    sInts[i + 1] = b;
    sInts[i + 2] = c;
    sInts[i + 3] = 0;
    sInts[i + 4] = 0;
    for (int f = s * FLOATS, e = f + FLOATS; f < e; f++) sFloats[f] = 0f;
    end();
  }

  private static int begin(int type, long time) {
    final int s = sHead;
    sType[s] = type;
    sTime[s] = time;
    return s;
  }

  private static void end() {
    sHead = (sHead + 1) % CAPACITY;
    if (sCount < CAPACITY) sCount++;
    sTotal++;
    if (sTotal % FLUSH_EVERY == 0) flushAsync();
  }

  private static int layoutId(String name) {
    for (int i = 0; i < sLayoutCount; i++) if (sLayouts[i].equals(name)) return i;
    if (sLayoutCount == MAX_LAYOUTS) return MAX_LAYOUTS - 1; // the last slot is shared past the limit
    sLayouts[sLayoutCount] = name;
    return sLayoutCount++;
  }

  // ---- Snapshot, file ------------------------------------------------------------------------

  /** A copy of the ring, oldest event first. */
  public static final class Snapshot {
    public final int count;
    public final long total;
    public final int[] type;
    public final long[] time;
    public final int[] ints;
    public final float[] floats;
    public final String[] layouts;

    Snapshot(int count, long total, String[] layouts) {
      this.count = count;
      this.total = total;
      this.type = new int[count];
      this.time = new long[count];
      this.ints = new int[count * INTS];
      this.floats = new float[count * FLOATS];
      this.layouts = layouts;
    }

    public int i(int event, int k) {
      return ints[event * INTS + k];
    }

    public float f(int event, int k) {
      return floats[event * FLOATS + k];
    }
  }

  public static synchronized Snapshot snapshot() {
    final String[] layouts = new String[sLayoutCount];
    System.arraycopy(sLayouts, 0, layouts, 0, sLayoutCount);
    final Snapshot out = new Snapshot(sCount, sTotal, layouts);
    final int start = (sHead - sCount + CAPACITY) % CAPACITY;
    for (int n = 0; n < sCount; n++) {
      final int s = (start + n) % CAPACITY;
      out.type[n] = sType[s];
      out.time[n] = sTime[s];
      System.arraycopy(sInts, s * INTS, out.ints, n * INTS, INTS);
      System.arraycopy(sFloats, s * FLOATS, out.floats, n * FLOATS, FLOATS);
    }
    return out;
  }

  /** Empties the ring and deletes the file (the switch went off, or a test starts). */
  public static void clear() {
    synchronized (MirzaDiag.class) {
      sHead = 0;
      sCount = 0;
      sTotal = 0;
      sLayoutCount = 0;
      sLayout = -1;
      sAlphabetLayout = -1;
      sOpenPopups = 0;
      sPreviews = 0;
      sVoice = -1;
      sPower = -1;
    }
    final File file = sFile;
    if (file != null) sIo.execute(() -> file.delete());
  }

  public static void flushAsync() {
    if (sFile != null) sIo.execute(sFlush);
  }

  /** Writes the ring to the file (background thread). With the switch off, the ring and the file go instead. */
  public static void flushNow() {
    final File file = sFile;
    if (file == null) return;
    final Gate g = gate;
    if (g == null || !g.on()) {
      synchronized (MirzaDiag.class) {
        if (sCount == 0) {
          file.delete();
          return;
        }
      }
      clear();
      file.delete();
      return;
    }
    final Snapshot s = snapshot();
    final File tmp = new File(file.getPath() + ".tmp");
    final File dir = file.getParentFile();
    if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return;
    try (DataOutputStream out =
        new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)))) {
      out.writeInt(FILE_VERSION);
      out.writeLong(SystemClock.uptimeMillis());
      out.writeLong(s.total);
      out.writeInt(s.layouts.length);
      for (String l : s.layouts) out.writeUTF(l);
      out.writeInt(s.count);
      for (int n = 0; n < s.count; n++) {
        out.writeByte(s.type[n]);
        out.writeLong(s.time[n]);
        for (int k = 0; k < INTS; k++) out.writeInt(s.i(n, k));
        for (int k = 0; k < FLOATS; k++) out.writeFloat(s.f(n, k));
      }
    } catch (Exception e) {
      tmp.delete();
      return;
    }
    if (!tmp.renameTo(file)) tmp.delete();
  }

  /**
   * Reads a ring written by an earlier run, before the events of this run. Times of the earlier run are moved before
   * this run's start (uptime restarts with the phone), so the order stays and the gaps inside each run are kept.
   */
  static void load(File file) {
    if (!file.isFile()) return;
    try (DataInputStream in =
        new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
      if (in.readInt() != FILE_VERSION) return;
      final long savedAt = in.readLong();
      final long total = in.readLong();
      final int layoutCount = Math.min(in.readInt(), MAX_LAYOUTS);
      final String[] layouts = new String[layoutCount];
      for (int i = 0; i < layoutCount; i++) layouts[i] = in.readUTF();
      final int count = Math.min(in.readInt(), CAPACITY);
      final int[] type = new int[count];
      final long[] time = new long[count];
      final int[] ints = new int[count * INTS];
      final float[] floats = new float[count * FLOATS];
      for (int n = 0; n < count; n++) {
        type[n] = in.readByte();
        time[n] = in.readLong();
        for (int k = 0; k < INTS; k++) ints[n * INTS + k] = in.readInt();
        for (int k = 0; k < FLOATS; k++) floats[n * FLOATS + k] = in.readFloat();
      }
      synchronized (MirzaDiag.class) {
        if (sLayoutCount > 0 || sTotal > 0) return; // this run has recorded already: keep it as it is
        sLayoutCount = layoutCount;
        System.arraycopy(layouts, 0, sLayouts, 0, layoutCount);
        final long shift = Math.min(0, SystemClock.uptimeMillis() - savedAt - 1);
        for (int n = 0; n < count; n++) {
          final int s = n % CAPACITY;
          sType[s] = type[n];
          sTime[s] = time[n] + shift;
          System.arraycopy(ints, n * INTS, sInts, s * INTS, INTS);
          System.arraycopy(floats, n * FLOATS, sFloats, s * FLOATS, FLOATS);
        }
        sCount = count;
        sHead = count % CAPACITY;
        sTotal = Math.max(total, count);
      }
    } catch (Exception ignored) {
      // A broken file is not used.
    }
  }

  /** Waits for the background writes queued so far (tests, and before a report is built). */
  public static void awaitIo() {
    try {
      sIo.submit(() -> {}).get();
    } catch (Exception ignored) {
      // Interrupted: the report is built from the ring as it is.
    }
  }
}
