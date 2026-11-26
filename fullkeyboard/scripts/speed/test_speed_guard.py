import tempfile
import unittest
from pathlib import Path

from speed_guard import button_center, collect_metrics, compare, editor_text, verify_typing


LEGACY = (
    "key_reaction n=250 p50=84 p95=197; char_written n=200 p50=88 p95=194; "
    "suggestions n=160 p50=1 p95=3; open n=6 p50=16 p95=33; switch n=10 p50=10 p95=18; slow_frames 90/100"
)
PHASES = "open_sample ms=33\n" + "open_sample ms=16\n" * 5 + "switch_sample ms=12\n" * 10
GFX = "Total frames rendered: 100\nJanky frames: 45 (45.00%)\n"


class ReleaseSpeedGateTest(unittest.TestCase):
    def setUp(self):
        self.baseline = Path(__file__).resolve().parents[1] / "speed_baseline.txt"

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
                self.assertTrue(any(name in line for line in compare(metrics, self.baseline)))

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


if __name__ == "__main__":
    unittest.main()
