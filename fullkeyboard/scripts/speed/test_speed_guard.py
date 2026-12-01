import tempfile
import unittest
from pathlib import Path

import speed_guard
from speed_guard import (
    build_tool, model_note, button_center, collect_metrics, compare, declared_keyboards, editor_text, keyboard_id, select_keyboard,
    stalled_other_app, verify_typing,
)


LEGACY = (
    "key_reaction n=250 p50=84 p95=197; char_written n=200 p50=88 p95=194; "
    "suggestions n=160 p50=1 p95=3; open n=6 p50=16 p95=33; switch n=10 p50=10 p95=18; slow_frames 90/100"
)
PHASES = "open_sample ms=33\n" + "open_sample ms=16\n" * 5 + "switch_sample ms=12\n" * 10
GFX = "Total frames rendered: 100\nJanky frames: 45 (45.00%)\n"


class ReleaseSpeedGateTest(unittest.TestCase):
    def setUp(self):
        self.baseline = Path(__file__).resolve().parents[1] / "speed_baseline.txt"
        speed_guard.PACKAGE = "app.getmirza.keyboard"
        speed_guard.IME = "app.getmirza.keyboard/app.getmirza.qalam.FlowKeyboardService"

    def test_compares_the_existing_baselines_with_the_existing_noise_allowance(self):
        metrics = collect_metrics(LEGACY, PHASES, GFX, GFX)
        self.assertEqual([], compare(metrics, self.baseline))
        metrics["key_reaction"] = (126, 378)
        self.assertEqual([], compare(metrics, self.baseline))
        metrics["key_reaction"] = (127, 379)
        problems = compare(metrics, self.baseline)
        self.assertEqual(2, len(problems))
        self.assertTrue(all("key_reaction" in line for line in problems))

    def test_each_new_metric_can_block_a_release(self):
        with tempfile.TemporaryDirectory() as tmp:
            # Fixed rows: this checks the gate's rule, whatever the measured numbers in speed_baseline.txt are.
            baseline = Path(tmp) / "baseline.txt"
            baseline.write_text(
                "key_reaction 97 291\nchar_written 117 282\nsuggestions 1 7\nopen_cold 33 33 10 10\n"
                "open_warm 16 33 10 10\nswitch 10 18 10 10\ntyping_slow 9103 300\nswiping_slow 9477 300\n"
            )
            self.each_new_metric_blocks(baseline)

    def each_new_metric_blocks(self, baseline):
        independently_worse = {
            "open_cold": (999, 999),
            "open_warm": (999, 999),
            "switch": (999, 999),
            "typing_slow": (10001,),
            "swiping_slow": (10001,),
        }
        for name, value in independently_worse.items():
            with self.subTest(name=name):
                metrics = collect_metrics(LEGACY, PHASES, GFX, GFX)
                metrics[name] = value
                self.assertTrue(any(name in line for line in compare(metrics, baseline)))

    def test_missing_or_empty_measurements_are_errors(self):
        for legacy, phases, type_gfx, swipe_gfx in [
            (LEGACY.replace("n=160", "n=0"), PHASES, GFX, GFX),
            (LEGACY.replace("p95=197", "p95=?"), PHASES, GFX, GFX),
            (LEGACY, PHASES.replace("open_sample ms=16\n", ""), GFX, GFX),
            (LEGACY, PHASES.replace("switch_sample ms=12\n", ""), GFX, GFX),
            (LEGACY, PHASES, "", GFX),
            (LEGACY, PHASES, GFX, "Total frames rendered: 0\nJanky frames: 0\n"),
        ]:
            with self.subTest(legacy=legacy, phases=phases, type_gfx=type_gfx, swipe_gfx=swipe_gfx):
                with self.assertRaises(ValueError):
                    collect_metrics(legacy, phases, type_gfx, swipe_gfx)

    def test_a_newer_row_is_limited_by_its_own_measured_allowance(self):
        with tempfile.TemporaryDirectory() as tmp:
            baseline = Path(tmp) / "baseline.txt"
            rows = self.baseline.read_text().splitlines()
            rows = [row for row in rows if not row.startswith(("switch", "typing_slow"))]
            baseline.write_text("\n".join(rows + ["switch 10 18 2 5", "typing_slow 9000 470"]) + "\n")
            metrics = collect_metrics(LEGACY, PHASES, GFX, GFX)
            metrics["switch"], metrics["typing_slow"] = (12, 23), (9470,)
            self.assertEqual([], compare(metrics, baseline))
            metrics["switch"], metrics["typing_slow"] = (13, 24), (9471,)
            self.assertEqual(3, len(compare(metrics, baseline)))
            baseline.write_text("\n".join(rows + ["switch 10 18", "typing_slow 9000 470"]) + "\n")
            with self.assertRaises(ValueError):
                compare(metrics, baseline)

    def test_baseline_cannot_silently_omit_a_metric(self):
        with tempfile.TemporaryDirectory() as tmp:
            short_baseline = Path(tmp) / "baseline.txt"
            short_baseline.write_text("key_reaction 97 291\n")
            with self.assertRaises(ValueError):
                compare(collect_metrics(LEGACY, PHASES, GFX, GFX), short_baseline)

    def test_the_editor_must_have_exactly_the_injected_sequence(self):
        prefix = 'shell output\n<?xml version="1.0"?><hierarchy><node resource-id='
        resource = '"com.google.android.apps.messaging:id/compose_message_text"'
        suffix = '/></hierarchy>\nUI hierarchy dumped\n'
        expected = "سلام " * 40
        self.assertEqual(expected, editor_text(prefix + resource + f' text="{expected}"' + suffix))
        verify_typing(expected)
        for observed in [expected[:-1], expected.replace("سلام", "سال‌م", 1), "", expected + "م"]:
            with self.subTest(observed=observed):
                with self.assertRaises(ValueError):
                    verify_typing(observed)

    def test_a_switch_button_is_found_by_its_name_in_the_keyboard_window(self):
        dump = (
            '<node package="com.other" content-desc="صفحه‌کلید" bounds="[0,0][10,10]" />'
            '<node package="app.getmirza.keyboard" content-desc="صفحه‌کلید" bounds="[944,1246][1028,1330]" />'
        )
        self.assertEqual((986, 1288), button_center(dump, "صفحه‌کلید"))
        with self.assertRaises(ValueError):
            button_center(dump, "حالت صوتی")

    # K2: the keyboard is the one the build declares, and it must stay selected after its process is stopped.

    GBOARD = "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME"
    ONE_APP = "app.getmirza.keyboard/app.getmirza.qalam.FlowKeyboardService"  # since the one-keyboard change
    INSTALLED = (
        GBOARD + "\n"
        "app.getmirza.qalam/.FlowKeyboardService\n"
        + ONE_APP + "\n"
        "app.getmirza.keyboard.next/app.getmirza.keyboard.full.MirzaFullKeyboardService\n"
        "app.getmirza.keyboard.full/.MirzaFullKeyboardService\n"
    )

    @staticmethod
    def manifest(package, *services):
        """The shape of `aapt2 dump xmltree --file AndroidManifest.xml`; each service: (class, action)."""
        name = "http://schemas.android.com/apk/res/android:name(0x01010003)"
        lines = [
            "N: android=http://schemas.android.com/apk/res/android (line=8)",
            "  E: manifest (line=8)",
            f'    A: package="{package}" (Raw: "{package}")',
            "      E: application (line=40)",
            f'        A: {name}="app.getmirza.keyboard.full.MirzaApp" (Raw: "x")',
        ]
        for service, action in services:
            lines += [
                "          E: service (line=195)",
                "            A: http://schemas.android.com/apk/res/android:label(0x01010001)=@0x7f14015d",
                f'            A: {name}="{service}" (Raw: "{service}")',
                "              E: intent-filter (line=201)",
                "                  E: action (line=202)",
                f'                    A: {name}="{action}" (Raw: "{action}")',
                "              E: meta-data (line=205)",
                f'                A: {name}="android.view.im" (Raw: "android.view.im")',
            ]
        lines += [
            "          E: activity (line=213)",
            f'            A: {name}="app.getmirza.keyboard.full.MirzaSettings" (Raw: "x")',
            "              E: intent-filter (line=214)",
            "                  E: action (line=215)",
            f'                    A: {name}="android.view.InputMethod" (Raw: "x")',  # not a service: not a keyboard
        ]
        return "\n".join(lines) + "\n"

    def test_the_keyboard_is_read_from_the_manifest_of_the_build(self):
        ime = "android.view.InputMethod"
        one_app = self.manifest(
            "app.getmirza.keyboard",
            ("app.getmirza.keyboard.full.MirzaUpdateService", "android.intent.action.MAIN"),
            ("app.getmirza.qalam.FlowKeyboardService", ime),
        )
        self.assertEqual([self.ONE_APP], declared_keyboards(one_app))
        # The class name is not fixed in the gate: another name, and a short one, are found the same way.
        self.assertEqual(
            ["app.getmirza.keyboard.full/app.getmirza.keyboard.full.MirzaFullKeyboardService"],
            declared_keyboards(self.manifest("app.getmirza.keyboard.full", (".MirzaFullKeyboardService", ime))),
        )
        self.assertEqual([], declared_keyboards(self.manifest("app.getmirza.keyboard", ("a.B", "android.intent.action.MAIN"))))
        with self.assertRaises(ValueError):
            declared_keyboards("not a manifest")

    def test_the_keyboard_is_the_one_of_the_build_under_test_whatever_its_app_id(self):
        def of_build(package, service):
            return keyboard_id(self.INSTALLED, declared_keyboards(self.manifest(package, (service, "android.view.InputMethod"))))

        # The one-keyboard app: its id and the voice keyboard's class name (the line Android prints since that change).
        self.assertEqual(self.ONE_APP, of_build("app.getmirza.keyboard", "app.getmirza.qalam.FlowKeyboardService"))
        # The earlier id: Android prints the short form, the manifest has the long one.
        self.assertEqual(
            "app.getmirza.keyboard.full/.MirzaFullKeyboardService",
            of_build("app.getmirza.keyboard.full", "app.getmirza.keyboard.full.MirzaFullKeyboardService"),
        )
        self.assertEqual("app.getmirza.qalam/.FlowKeyboardService", of_build("app.getmirza.qalam", "app.getmirza.qalam.FlowKeyboardService"))
        with self.assertRaises(ValueError):  # the same class in another app is not this build's keyboard
            of_build("app.getmirza.keyboard.other", "app.getmirza.qalam.FlowKeyboardService")
        with self.assertRaises(ValueError):  # this app is installed, but with another keyboard class
            of_build("app.getmirza.keyboard", "app.getmirza.keyboard.full.MirzaFullKeyboardService")
        with self.assertRaises(ValueError):  # a build with no keyboard
            keyboard_id(self.INSTALLED, [])
        with self.assertRaises(ValueError):  # a build with two keyboards: which one is measured?
            keyboard_id(self.INSTALLED, [self.ONE_APP, "app.getmirza.keyboard.full/app.getmirza.keyboard.full.MirzaFullKeyboardService"])

    def test_an_already_running_session_measures_the_selected_mirza_keyboard(self):
        self.assertEqual(self.ONE_APP, keyboard_id(self.INSTALLED, None, self.ONE_APP))
        only = self.GBOARD + "\n" + self.ONE_APP + "\n"
        self.assertEqual(self.ONE_APP, keyboard_id(only, None, self.GBOARD))
        with self.assertRaises(ValueError):  # several are installed and another keyboard is selected: which one is meant?
            keyboard_id(self.INSTALLED, None, self.GBOARD)
        with self.assertRaises(ValueError):
            keyboard_id(self.GBOARD + "\n", None, self.GBOARD)

    def test_the_build_tools_are_the_newest_installed_not_a_fixed_version(self):
        with tempfile.TemporaryDirectory() as tmp:
            sdk = Path(tmp)
            for version in ("9.0.0", "36.1.0", "37.0.0", "10.0.0"):
                (sdk / "build-tools" / version).mkdir(parents=True)
                (sdk / "build-tools" / version / "aapt2").touch()
            (sdk / "build-tools/38.0.0").mkdir()  # a newer folder without the tool
            self.assertEqual(str(sdk / "build-tools/37.0.0/aapt2"), build_tool("aapt2", sdk))
            with self.assertRaisesRegex(ValueError, "no d8 under"):
                build_tool("d8", sdk)

    def test_only_another_apps_not_responding_dialog_may_be_answered(self):
        """Seen on 27 Nov on a busy host: System UI's dialog covered the draft and no keyboard could open."""
        package = "app.getmirza.keyboard"
        self.assertTrue(stalled_other_app("Window{5ef7bf u0 Application Not Responding: com.android.systemui}", package))
        # The keyboard's own dialog is a result of the run, never dismissed.
        self.assertFalse(stalled_other_app("Window{5ef7bf u0 Application Not Responding: app.getmirza.keyboard}", package))
        self.assertFalse(stalled_other_app("Window{1 u0 com.google.android.apps.messaging/com.google.android.apps.messaging.main.MainActivity}", package))
        self.assertFalse(stalled_other_app("unknown", package))

    def test_the_keyboard_is_selected_again_when_android_drops_it_after_a_stop(self):
        """Seen on 27 Nov: a moment after `am force-stop`, Android selected Gboard; a selection made before that was lost."""
        mirza = speed_guard.IME
        gboard = "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME"
        answers = iter([mirza, gboard, mirza, mirza, mirza, mirza, mirza])  # still ours, then dropped, then kept
        sets = []
        select_keyboard(selected=lambda: next(answers), select=lambda: sets.append(1), sleep=lambda s: None, after_stop=True)
        self.assertEqual(1, len(sets))
        # Android never keeps it: an error that names the keyboard it selected instead.
        with self.assertRaisesRegex(ValueError, "LatinIME"):
            select_keyboard(selected=lambda: gboard, select=lambda: None, sleep=lambda s: None, after_stop=True)
        # Not after a stop: one check is enough when it is already selected.
        calls = []
        select_keyboard(selected=lambda: calls.append(1) or mirza, select=lambda: self.fail("already selected"), sleep=lambda s: None, after_stop=False)
        self.assertEqual(1, len(calls))


if __name__ == "__main__":
    unittest.main()


class NextWordModelNoteTest(unittest.TestCase):
    """The emulator is x86_64; a release APK carries the model's engine for arm64 phones only."""

    def apk(self, *names):
        import zipfile
        path = Path(tempfile.mkdtemp()) / "app.apk"
        with zipfile.ZipFile(path, "w") as z:
            for name in names:
                z.writestr(name, b"x")
        return path

    def test_a_release_apk_without_the_emulators_engine_says_the_model_was_not_measured(self):
        note = model_note(self.apk("assets/nextword_lm.int8.onnx", "lib/arm64-v8a/libonnxruntime.so"))
        self.assertIn("NOT measured", note)
        self.assertIn("full_lm_speed", note)

    def test_an_apk_with_the_emulators_engine_says_the_model_ran(self):
        note = model_note(self.apk("assets/nextword_lm.int8.onnx", "lib/x86_64/libonnxruntime.so"))
        self.assertIn("measured with the next-word model", note)

    def test_an_apk_without_the_model_says_so(self):
        self.assertIn("no next-word model", model_note(self.apk("lib/x86_64/libonnxruntime.so")))

