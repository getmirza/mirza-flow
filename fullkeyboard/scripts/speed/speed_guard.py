#!/usr/bin/env python3
"""Drive the release APK on qalam-emu and compare the measured workloads."""
import argparse
import hashlib
import os
import re
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET
from pathlib import Path

HERE = Path(__file__).resolve().parent
BASELINE = HERE.parent / "speed_baseline.txt"
REPORTS = HERE.parent.parent / "mirza/build/reports/speed"
# The app id and the keyboard's id come from the build under test (main): the id is not fixed in this script.
PACKAGE = None
IME = None
SERIAL = "emulator-5554"
EDITOR = "com.google.android.apps.messaging:id/compose_message_text"
FONT_AND_LAYOUT = "Persian keys, number row on, 1080×1920 portrait"
FIELD = (720, 1775)  # the draft field while no keyboard is shown; below the keys when one is
TO_KEYS = "صفحه‌کلید"
TO_VOICE = "حالت صوتی"
REPEATS = 40
SWIPES = 15
LEGACY_TAPS = (
    '"60 1215" "167 1215" "273 1375" "380 1375" "487 1535" '
    '"590 1215" "697 1375" "803 1535" "572 1693"'
)
LEGACY_MIN_COUNTS = {"key_reaction": 150, "char_written": 200, "suggestions": 50}
FRAME_METRICS = {"typing_slow", "swiping_slow"}
METRICS = {*LEGACY_MIN_COUNTS, "open_cold", "open_warm", "switch", *FRAME_METRICS}


def percentiles(values):
    ordered = sorted(values)
    return ordered[(len(ordered) - 1) // 2], ordered[(95 * len(ordered) + 99) // 100 - 1]


def frame_rate(stats):
    total = re.search(r"^Total frames rendered: (\d+)$", stats, re.M)
    janky = re.search(r"^Janky frames: (\d+)\b", stats, re.M)
    if not total or not janky or not 0 <= int(janky[1]) <= int(total[1]) or int(total[1]) < 30:
        raise ValueError("missing or insufficient gfxinfo frame samples")
    return (round(int(janky[1]) * 10000 / int(total[1])),)


def collect_metrics(legacy_log, phases, typing_frames, swipe_frames):
    lines = [line for line in legacy_log.splitlines() if "char_written n=" in line]
    if not lines:
        raise ValueError("the legacy typing workload produced no speed report")
    latest = lines[-1]
    metrics = {}
    for name, minimum in LEGACY_MIN_COUNTS.items():
        match = re.search(rf"\b{name} n=(\d+) p50=(\d+) p95=(\d+);", latest)
        if not match or int(match[1]) < minimum or int(match[2]) > int(match[3]):
            raise ValueError(f"invalid or insufficient {name} samples")
        metrics[name] = (int(match[2]), int(match[3]))
    opens = [int(ms) for ms in re.findall(r"\bopen_sample ms=(\d+)$", phases, re.M)]
    switches = [int(ms) for ms in re.findall(r"\bswitch_sample ms=(\d+)$", phases, re.M)]
    if len(opens) < 6 or len(switches) != 10:
        raise ValueError(f"expected a cold open, five warm opens and ten switches, saw {len(opens)} opens and {len(switches)} switches")
    metrics["open_cold"] = percentiles(opens[:1])
    metrics["open_warm"] = percentiles(opens[1:])
    metrics["switch"] = percentiles(switches)
    metrics["typing_slow"] = frame_rate(typing_frames)
    metrics["swiping_slow"] = frame_rate(swipe_frames)
    return metrics


def compare(metrics, baseline):
    """The three old rows keep the old rule (30% or 10 ms). Each newer row carries its own allowance, the spread
    seen between repeated runs of one build: `name p50 p95 +p50 +p95`, or `name basis_points +basis_points`."""
    limits = {}
    for line in baseline.read_text().splitlines():
        fields = line.split()
        if not fields or fields[0].startswith("#"):
            continue
        name, *numbers = fields
        stats = 1 if name in FRAME_METRICS else 2
        own_allowance = name not in LEGACY_MIN_COUNTS
        if name not in METRICS or name in limits or len(numbers) != (stats * 2 if own_allowance else stats):
            raise ValueError(f"invalid baseline row: {line}")
        values = tuple(int(value) for value in numbers)
        base = values[:stats]
        if not all(0 <= value <= 10000 for value in values) or base != tuple(sorted(base)):
            raise ValueError(f"invalid baseline values: {line}")
        allowed = values[stats:] if own_allowance else tuple(max(v * 13 // 10, v + 10) - v for v in base)
        limits[name] = tuple(zip(base, allowed))
    if set(limits) != METRICS or set(metrics) != METRICS:
        raise ValueError("a required speed metric is missing from the run or baseline")
    problems = []
    for name, reference in limits.items():
        labels = ("basis points",) if name in FRAME_METRICS else ("p50 ms", "p95 ms")
        if len(metrics[name]) != len(reference):
            raise ValueError(f"invalid measurements for {name}")
        for label, actual, (base, allowed) in zip(labels, metrics[name], reference):
            if actual > base + allowed:
                problems.append(f"WORSE: {name} {label}={actual} (baseline {base}, limit {base + allowed})")
    return problems


def editor_text(xml):
    tree = re.search(r"<hierarchy\b.*?</hierarchy>", xml, re.S)
    if not tree:
        raise ValueError("the editor hierarchy is unavailable")
    for node in ET.fromstring(tree[0]).iter("node"):
        if node.get("resource-id") == EDITOR:
            return node.get("text", "")
    raise ValueError("Messages did not open the benchmark draft")


def verify_typing(text):
    expected = "سلام " * REPEATS
    if text != expected:
        first = next((i for i, (a, b) in enumerate(zip(text, expected)) if a != b), min(len(text), len(expected)))
        raise ValueError(f"10 taps/s changed the typed sequence at index {first}; expected {len(expected)} characters, got {len(text)}")


def run(*argv, timeout=30):
    result = subprocess.run(argv, check=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout)
    return result.stdout.decode("utf-8")


def adb(*argv, timeout=30):
    return run("adb", "-s", SERIAL, *argv, timeout=timeout)


def tap(x, y):
    adb("shell", "input", "tap", str(x), str(y))


def button_center(xml, name):
    """Centre of the keyboard's own button with this accessibility name, in a `uiautomator dump --windows` result."""
    for node in re.findall(r"<node\b[^>]*>", xml):
        bounds = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if f'package="{PACKAGE}"' in node and f'content-desc="{name}"' in node and bounds:
            left, top, right, bottom = map(int, bounds.groups())
            return (left + right) // 2, (top + bottom) // 2
    raise ValueError(f"the keyboard shows no «{name}» button")


def find_button(name):
    return button_center(adb("exec-out", "uiautomator", "dump", "--windows", "/dev/tty"), name)


def full_id(keyboard):
    """`package/.Class`, as Android prints an id, in its long form `package/package.Class`."""
    package, _, name = keyboard.partition("/")
    return f"{package}/{package + name if name.startswith('.') else name}"


def declared_keyboards(manifest):
    """Ids of the keyboards an APK declares, from `aapt2 dump xmltree --file AndroidManifest.xml`: each service
    that answers `android.view.InputMethod`. The class name is the build's, not this script's."""
    package = re.search(r'^\s*A: package="([^"]+)"', manifest, re.M)
    if not package:
        raise ValueError("the APK's manifest names no app id")
    found, service, depth = [], None, 0
    for line in manifest.splitlines():
        indent, text = len(line) - len(line.lstrip()), line.strip()
        name = re.search(r'^A: \S*android:name\(0x01010003\)="([^"]+)"', text)
        if text.startswith("E: "):
            if indent <= depth:
                service = None
            if text.startswith("E: service "):
                service, depth = "", indent
        elif name and service == "":
            service = name[1]
        elif name and service and name[1] == "android.view.InputMethod":
            found.append(full_id(f"{package[1]}/{service}"))
    return found


def keyboard_id(installed, declared, selected=None):
    """The id, as Android prints it in `ime list -a -s`, of the keyboard to measure: the one the build under test
    declares (`declared`, from its manifest), or, with no build (an already running session), the selected Mirza
    keyboard, or the only Mirza keyboard installed."""
    lines = installed.split()
    if declared is not None:
        ours = [line for line in lines if full_id(line) in declared]
        if len(declared) != 1 or len(ours) != 1:
            raise ValueError(f"expected one keyboard in the build and that one installed; the build declares "
                             f"{declared or 'none'}, installed of these: {ours or 'none'}")
        return ours[0]
    ours = [line for line in lines if line.startswith("app.getmirza.")]
    if selected in ours:
        return selected
    if len(ours) != 1:
        raise ValueError(f"expected one Mirza keyboard, found: {ours or 'none'}; select the one to measure first")
    return ours[0]


def selected_keyboard():
    return adb("shell", "settings", "get", "secure", "default_input_method").strip()


def select_keyboard(selected=selected_keyboard, select=None, sleep=time.sleep, after_stop=False):
    """Selects the keyboard and returns once Android keeps it selected.

    After `am force-stop` of the selected keyboard, Android selects another keyboard about 0.1 s later (measured
    27 Nov 2026, three of three). An `ime set` sent before that moment is lost: Gboard then opens in the draft, and
    the gate waited 30 s for a Mirza process that never started. So after a stop, wait for that change first."""
    select = select or (lambda: (adb("shell", "ime", "enable", IME), adb("shell", "ime", "set", IME)))
    now = selected()
    if after_stop:
        for _ in range(10):
            if now != IME:
                break
            sleep(0.2)
            now = selected()
    kept = 0
    for _ in range(40):
        if now == IME:
            kept += 1
            if kept == (4 if after_stop else 1):
                return
        else:
            kept = 0
            select()
        sleep(0.25)
        now = selected()
    raise ValueError(f"Android does not keep the Mirza keyboard selected; it selected {now}")


def front_window():
    front = re.search(r"mCurrentFocus=(.*)", adb("shell", "dumpsys", "window"))
    return front[1].strip() if front else "unknown"


def stalled_other_app(front, package):
    """True when the window in front is Android's "isn't responding" dialog for an app other than the keyboard
    under test. On a busy host System UI gets one after the boot and it covers the draft (27 Nov 2026, twice). The
    gate may answer "wait" to that one. The keyboard's own dialog is never answered: it is a result."""
    stalled = re.search(r"Application Not Responding: ([\w.]+)", front)
    return bool(stalled) and stalled[1] != package


def wait_for_stalled_app():
    if not stalled_other_app(front_window(), PACKAGE):
        return
    print("Android shows a not-responding dialog for another app; answering «wait»:", front_window(), flush=True)
    for node in re.findall(r"<node\b[^>]*>", adb("exec-out", "uiautomator", "dump", "--windows", "/dev/tty")):
        bounds = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if 'resource-id="android:id/aerr_wait"' in node and bounds:
            left, top, right, bottom = map(int, bounds.groups())
            tap((left + right) // 2, (top + bottom) // 2)
            time.sleep(2)
            return


def keyboard_pid():
    """Waits until the keyboard's process is up and its window is shown; a fixed sleep is too short on a busy host."""
    deadline = time.monotonic() + 30
    tries = 0
    while time.monotonic() < deadline:
        try:
            pid = adb("shell", "pidof", PACKAGE).strip()
            if pid and "mInputShown=true" in adb("shell", "dumpsys", "input_method"):
                return pid
        except subprocess.CalledProcessError:
            pass  # pidof found no process yet
        tries += 1
        if tries % 6 == 0:
            wait_for_stalled_app()
            tap(*FIELD)  # Messages was not ready for the first tap
        time.sleep(0.5)
    # Say what is on the screen instead: another keyboard, or no keyboard at all.
    shown = "mInputShown=true" in adb("shell", "dumpsys", "input_method")
    # The window in front: on a busy host a "System UI isn't responding" dialog covered the draft (27 Nov 2026).
    raise ValueError("the keyboard did not open in the benchmark draft within 30 s "
                     f"(selected keyboard: {selected_keyboard()}; a keyboard is shown: {shown}; "
                     f"window in front: {front_window()})")


def open_draft():
    adb("shell", "am", "start", "-W", "-a", "android.intent.action.SENDTO", "-d", "sms:7777")
    time.sleep(2)
    tap(*FIELD)
    time.sleep(2)


def clear_draft():
    adb("shell", "input keycombination 113 29; input keyevent 67")
    time.sleep(0.4)


def android_sdk():
    return Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or "/opt/android-sdk")


def build_tool(name, sdk=None):
    """The tool from the newest installed build-tools; no version is fixed here."""
    folder = (sdk or android_sdk()) / "build-tools"
    found = sorted(folder.glob(f"*/{name}"), key=lambda tool: [int(part) for part in re.findall(r"\d+", tool.parent.name)])
    if not found:
        raise ValueError(f"no {name} under {folder}; install the Android build-tools or set ANDROID_HOME")
    return str(found[-1])


def compile_driver(output):
    android_jar = android_sdk() / "platforms/android-36/android.jar"
    d8 = build_tool("d8")
    run("javac", "--release", "11", "-cp", str(android_jar), "-d", str(output), str(HERE / "SpeedInput.java"))
    run(str(d8), "--min-api", "35", "--lib", str(android_jar), "--output", str(output), str(output / "SpeedInput.class"))
    adb("push", str(output / "classes.dex"), "/data/local/tmp/mirza-speed-input.dex")


def inject(workload, count):
    output = adb("shell", "CLASSPATH=/data/local/tmp/mirza-speed-input.dex", "app_process", "/", "SpeedInput",
                 workload, str(count), timeout=45).strip()
    if output:
        print(output)


def capture(output, name, data):
    (output / name).write_text(data)
    return data


def measure(output):
    def frames(workload, count):
        clear_draft()
        adb("shell", "dumpsys", "gfxinfo", PACKAGE, "reset")
        inject(workload, count)
        time.sleep(0.6)
        return capture(output, f"{workload}.gfxinfo", adb("shell", "dumpsys", "gfxinfo", PACKAGE))

    compile_driver(output)
    select_keyboard()
    adb("shell", "am", "force-stop", "com.google.android.apps.messaging")
    open_draft()
    keyboard_pid()
    # The two switch buttons are found by name: their place changes with the panel's layout.
    try:
        to_keys = find_button(TO_KEYS)
        tap(*to_keys)
        time.sleep(0.7)
        to_voice = find_button(TO_VOICE)
    except ValueError:
        to_voice = find_button(TO_VOICE)
        tap(*to_voice)
        time.sleep(0.7)
        to_keys = find_button(TO_KEYS)
        tap(*to_keys)
        time.sleep(0.7)
    clear_draft()
    adb("shell", "input", "keyevent", "4")
    adb("shell", "am", "force-stop", PACKAGE)
    select_keyboard(after_stop=True)
    open_draft()
    pid = keyboard_pid()
    adb("shell", f"for i in 1 2 3 4 5; do input keyevent 4; sleep .5; input tap {FIELD[0]} {FIELD[1]}; sleep .7; done")
    adb("shell", f"for i in 1 2 3 4 5; do input tap {to_voice[0]} {to_voice[1]}; sleep .7; "
                 f"input tap {to_keys[0]} {to_keys[1]}; sleep .7; done")
    phases = capture(output, "lifecycle.log", adb("logcat", "-d", "--pid", pid, "-s", "MirzaSpeed:D"))
    adb("shell", f"for i in $(seq 1 25); do for p in {LEGACY_TAPS}; do input tap $p; done; done", timeout=180)
    legacy = capture(output, "legacy.log", adb("logcat", "-d", "--pid", pid, "-s", "MirzaSpeed:I"))
    # Record the whole burst before checking its text, so a failure still retains both frame workloads.
    typing_frames = frames("type", REPEATS)
    typed = editor_text(capture(output, "typing.xml", adb("exec-out", "uiautomator", "dump", "/dev/tty")))
    capture(output, "typing.log", adb("logcat", "-d", "--pid", pid, "-s", "MirzaSpeed:D"))
    swipe_frames = frames("swipe", SWIPES)
    swiped = editor_text(capture(output, "swiping.xml", adb("exec-out", "uiautomator", "dump", "/dev/tty")))
    clear_draft()
    if len(swiped.split()) != SWIPES:
        raise ValueError(f"expected {SWIPES} swipe outputs, observed {len(swiped.split())}")
    return collect_metrics(legacy, phases, typing_frames, swipe_frames), typed


def model_note(apk):
    """What this gate says about the next-word model: the emulator runs x86_64, and a release APK ships the model's
    engine for arm64 phones only, so there the gate measures the word tables alone (keyboard/SPEED.md)."""
    import zipfile
    with zipfile.ZipFile(apk) as z:
        names = set(z.namelist())
    if not any(n.endswith("nextword_lm.int8.onnx") for n in names):
        return "Next-word model: no next-word model in this APK"
    if "lib/x86_64/libonnxruntime.so" in names:
        return "Next-word model: measured with the next-word model (the APK has the emulator's engine)"
    return ("Next-word model: NOT measured. This APK has no x86_64 engine, so on the emulator the word tables answered "
            "alone. Phone timings come from the full_lm_speed and full_lm_speed_gate usage events (keyboard/SPEED.md).")


def apk_keyboards(apk):
    """The keyboards the APK declares, so the gate follows the build when its app id or class name changes."""
    return declared_keyboards(run(build_tool("aapt2"), "dump", "xmltree", "--file", "AndroidManifest.xml", str(apk)))


def main():
    global PACKAGE, IME
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--release", type=Path, metavar="APK", help="start qalam-emu, install and gate this APK, then stop it")
    mode.add_argument("--measure", action="store_true", help="collect evidence on an already running qalam-emu")
    args = parser.parse_args()
    REPORTS.mkdir(parents=True, exist_ok=True)
    output = Path(tempfile.mkdtemp(prefix="run-", dir=REPORTS))
    print(f"Speed evidence: {output}", flush=True)
    started = False
    log_level = None
    model = ""
    try:
        status = run("qalam-emu", "status").strip()
        if args.release:
            if status != "not running":
                raise ValueError("qalam-emu is in use; release gate needs its own session")
            result = run("qalam-emu", "start", "20", timeout=260)
            started = result.startswith("started;")
            if not started or "booted\n" not in result.split("waiting for boot...\n", 1)[-1]:
                raise ValueError(result.strip())
        elif not status.startswith("running;"):
            raise ValueError("run qalam-emu status and start your own benchmark session first")

        if adb("shell", "getprop", "ro.kernel.qemu").strip() != "1":
            raise ValueError("speed gate requires the qalam emulator")
        if not adb("shell", "wm size").strip().endswith("1080x1920"):
            raise ValueError(f"configure {FONT_AND_LAYOUT}")
        if adb("shell", "getprop", "ro.build.version.sdk").strip() != "35":
            raise ValueError("speed fixture requires Android 15 / API 35")
        declared = None
        if args.release:
            apk = args.release.resolve(strict=True)
            declared = apk_keyboards(apk)
            adb("install", "-r", str(apk), timeout=120)
            print("Installed APK SHA-256:", hashlib.sha256(apk.read_bytes()).hexdigest())
            model = model_note(apk)
            print(model, flush=True)
        IME = keyboard_id(adb("shell", "ime", "list", "-a", "-s"), declared, selected_keyboard())
        PACKAGE = IME.split("/")[0]
        print("Keyboard under test:", IME)
        log_level = adb("shell", "getprop", "log.tag.MirzaSpeed").strip()
        adb("shell", "setprop", "log.tag.MirzaSpeed", "DEBUG")

        metrics, typed = measure(output)
        for name, values in metrics.items():
            print(name, *values)
        verify_typing(typed)
        print(f"10 taps/s: all {len(typed)} characters in order")
        if not args.measure:
            problems = compare(metrics, BASELINE)
            if problems:
                raise ValueError("\n".join(problems))
            print("OK: all speed measurements are within the baseline noise allowances")
            if args.release and "NOT measured" in model:
                print("OK covers the keyboard without the next-word model only; " + model)
        return 0
    except (OSError, ValueError, ET.ParseError, subprocess.SubprocessError) as error:
        print(f"FAIL: {error}", file=sys.stderr)
        if isinstance(error, subprocess.CalledProcessError):
            print(error.output.decode("utf-8", errors="replace").strip(), file=sys.stderr)
        return 1
    finally:
        try:
            if log_level is not None:
                quoted = log_level or "''"
                adb("shell", "setprop", "log.tag.MirzaSpeed", quoted)
                adb("shell", "rm", "-f", "/data/local/tmp/mirza-speed-input.dex")
        finally:
            if started:
                print(run("qalam-emu", "stop").strip())


if __name__ == "__main__":
    sys.exit(main())
