import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.MotionEvent;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Locale;

/** Runs as Android's shell user on the Android 15 benchmark emulator. */
public final class SpeedInput {
    private final Object inputManager;
    private final Method inject;

    private SpeedInput() throws ReflectiveOperationException {
        Class<?> type = Class.forName("android.hardware.input.InputManagerGlobal");
        inputManager = type.getMethod("getInstance").invoke(null);
        inject = type.getMethod("injectInputEvent", InputEvent.class, int.class);
    }

    public static void main(String[] args) throws Exception {
        SpeedInput driver = new SpeedInput();
        switch (args[0]) {
            case "type":
                driver.typeAtTenPerSecond(Integer.parseInt(args[1]));
                break;
            case "swipe":
                driver.swipe(Integer.parseInt(args[1]));
                break;
            default:
                throw new IllegalArgumentException("Expected type or swipe");
        }
    }

    private void typeAtTenPerSecond(int repetitions) throws Exception {
        // «سلام» + space, on the stock Persian layout with the number row.
        int[][] points = {{168, 1420}, {492, 1420}, {598, 1420}, {922, 1420}, {520, 1704}};
        long start = SystemClock.uptimeMillis() + 100;
        long maxLate = 0;
        int tap = 0;
        long firstDown = 0;
        long previousDown = 0;
        long[] jitter = new long[repetitions * points.length - 1];
        for (int i = 0; i < repetitions; i++) {
            for (int[] point : points) {
                long at = start + 100L * tap;
                waitUntil(at);
                long down = SystemClock.uptimeMillis();
                maxLate = Math.max(maxLate, down - at);
                if (tap == 0) firstDown = down;
                else jitter[tap - 1] = Math.abs(down - previousDown - 100);
                previousDown = down;
                tap++;
                motion(down, MotionEvent.ACTION_DOWN, point[0], point[1]);
                waitUntil(down + 20);
                motion(down, MotionEvent.ACTION_UP, point[0], point[1]);
            }
        }
        Arrays.sort(jitter);
        long p95Jitter = jitter[(int) Math.ceil(jitter.length * 0.95) - 1];
        double meanGap = (previousDown - firstDown) / (double) jitter.length;
        System.out.printf(Locale.ROOT, "Injected %d taps; mean gap %.2f ms, p95 jitter %d ms, max lateness %d ms%n",
                tap, meanGap, p95Jitter, maxLate);
        if (Math.abs(meanGap - 100) > 1 || p95Jitter > 35 || maxLate >= 100) {
            throw new IllegalStateException("Emulator could not sustain the tap schedule");
        }
    }

    private void swipe(int count) throws Exception {
        for (int i = 0; i < count; i++) {
            // The path passes through س → ل → ا → م on their shared row.
            long start = SystemClock.uptimeMillis();
            motion(start, MotionEvent.ACTION_DOWN, 168, 1420);
            for (int step = 1; step < 24; step++) {
                waitUntil(start + 16L * step);
                motion(start, MotionEvent.ACTION_MOVE, 168 + (922 - 168) * step / 24, 1420);
            }
            waitUntil(start + 384);
            motion(start, MotionEvent.ACTION_UP, 922, 1420);
            waitUntil(start + 850);
        }
    }

    private void motion(long down, int action, int x, int y) throws Exception {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try {
            if (!Boolean.TRUE.equals(inject.invoke(inputManager, event, 0))) {
                throw new IllegalStateException("Android rejected touch injection");
            }
        } finally {
            event.recycle();
        }
    }

    private static void waitUntil(long at) {
        long remaining = at - SystemClock.uptimeMillis();
        if (remaining > 0) SystemClock.sleep(remaining);
    }
}
