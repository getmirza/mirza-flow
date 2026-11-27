import tempfile
import unittest
from pathlib import Path

import speed_guard
from speed_guard import button_center, collect_metrics, compare, editor_text, keyboard_id, select_keyboard, verify_typing


LEGACY = (
    "key_reaction n=250 p50=84 p95=197; char_written n=200 p50=88 p95=194; "
    "suggestions n=160 p50=1 p95=3; open n=6 p50=16 p95=33; switch n=10 p50=10 p95=18; slow_frames 90/100"
)
PHASES = "open_sample ms=33\n" + "open_sample ms=16\n" * 5 + "switch_sample ms=12\n" * 10
GFX = "Total frames rendered: 100\nJanky frames: 45 (45.00%)\n"


class ReleaseSpeedGateTest(unittest.TestCase):
    def setUp(self):
        self.baseline = Path(__file__).resolve().parents[1] / "speed_baseline.txt"
        speed_guard.PACKAGE = "app.getmirza.keyboard.full"
        speed_guard.IME = "app.getmirza.keyboard.full/.MirzaFullKeyboardService"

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
            '<node package="app.getmirza.keyboard.full" content-desc="صفحه‌کلید" bounds="[944,1246][1028,1330]" />'
        )
        self.assertEqual((986, 1288), button_center(dump, "صفحه‌کلید"))
        with self.assertRaises(ValueError):
            button_center(dump, "حالت صوتی")

    # K2: the app id comes from the build, and the keyboard must stay selected after its process is stopped.

    INSTALLED = (
        "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME\n"
        "app.getmirza.qalam/.FlowKeyboardService\n"
        "app.getmirza.keyboard/.full.MirzaFullKeyboardService\n"
        "app.getmirza.keyboard.next/app.getmirza.keyboard.full.MirzaFullKeyboardService\n"
        "app.getmirza.keyboard.full/.MirzaFullKeyboardService\n"
    )

    def test_the_keyboard_is_the_one_of_the_build_under_test_whatever_its_app_id(self):
        self.assertEqual("app.getmirza.keyboard.full/.MirzaFullKeyboardService", keyboard_id(self.INSTALLED, "app.getmirza.keyboard.full"))
        # The same build under the app id of the one-keyboard change.
        self.assertEqual("app.getmirza.keyboard/.full.MirzaFullKeyboardService", keyboard_id(self.INSTALLED, "app.getmirza.keyboard"))
        with self.assertRaises(ValueError):
            keyboard_id(self.INSTALLED, "app.getmirza.qalam")  # installed, but not the full keyboard
        with self.assertRaises(ValueError):
            keyboard_id(self.INSTALLED, "app.getmirza.keyboard.other")

    def test_an_already_running_session_measures_the_selected_mirza_keyboard(self):
        selected = "app.getmirza.keyboard/.full.MirzaFullKeyboardService"
        self.assertEqual(selected, keyboard_id(self.INSTALLED, None, selected))
        only = "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME\napp.getmirza.keyboard/.full.MirzaFullKeyboardService\n"
        self.assertEqual(selected, keyboard_id(only, None, "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME"))
        with self.assertRaises(ValueError):  # three are installed and another keyboard is selected: which one is meant?
            keyboard_id(self.INSTALLED, None, "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME")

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
