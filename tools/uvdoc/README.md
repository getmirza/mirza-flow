# UVDoc for the scanner («صاف‌کردن خودکار خمیدگی»)

The app flattens a bent page with UVDoc (`UvDocModel`, `PageUnwarp`, `UnwarpMath`). This folder makes the model file
the app downloads and holds the Python reference the Kotlin code is checked against.

- Source: <https://github.com/tanguymagne/UVDoc>, commit `4c9b82b537057aff2526e6dd118a847cdd072e82`,
  weights `model/best_model.pkl` (sha256 `7e90861b8a516eb4bc51f84bd889cb77275743d2d1d3ca8091951ec9f2b7da23`).
- Licence: MIT, © 2023 Tanguy Magne (`LICENSE-UVDoc`; host it beside the model file). The app shows
  «UVDoc © Tanguy Magne, MIT» beside the model.
- The model file is not in git. The app downloads `uvdoc.onnx` (below) from
  `https://getmirza.ir/app/engine/models/uvdoc/model.onnx` (the web server serves `models/<id>/model.onnx`), with
  `LICENSE-UVDoc` beside it as `.../models/uvdoc/LICENSE`. Address, size and SHA-256 are the constants at the top of
  `UvDocModel.kt`; on the phone the file is `no_backup/scan-uvdoc/uvdoc.onnx`.

| File | Size | SHA-256 |
|---|---|---|
| `uvdoc.onnx` (the app's: 16-bit stored weights, 32-bit arithmetic) | 15,823,658 | `95d42c3e483f389a54e972deb77791053625d2d9dbd0f0f546fe96ae389b4f17` |
| `uvdoc.fp32.onnx` (the weights as they are) | 31,601,637 | `f4d35d42183d9c8acf852a1344fe9fc526cfb6fbbeb47816a7b4c26b5f7b46f3` |

Made on uln with torch 2.15.0 (CPU), onnx 1.23.2, onnxruntime 1.23.2, opset 17; two runs give the same bytes.

```bash
git clone https://github.com/tanguymagne/UVDoc /tmp/uvdoc-src/repo && git -C /tmp/uvdoc-src/repo checkout 4c9b82b
uv venv .venv && uv pip install --python .venv/bin/python --index-url https://download.pytorch.org/whl/cpu torch
uv pip install --python .venv/bin/python onnx onnxruntime opencv-python-headless numpy
.venv/bin/python export_onnx.py /tmp/uvdoc-src/repo /tmp/uvdoc-out <a few photos of bent pages>
.venv/bin/python reference.py parity /tmp/uvdoc-out/uvdoc.onnx /tmp/uvdoc-out/parity <the same photos>
./gradlew :app:testDebugUnitTest --tests '*UnwarpMathTest*' -i | grep PARITY
```

`export_onnx.py` refuses a file whose answer differs from PyTorch: 32-bit by more than 1e-5 (measured 1.7e-6), the
app's file by more than 2e-4 (measured 7.4e-5, under a tenth of a pixel on a 2600-pixel page).

## What was measured (12 Dec 2026, six photos of the UVDoc benchmark with their flat originals)

Mean distance of each point of the result from its place on the flat original, in pixels of a 600 x 848 page (lower
is better). "Far": the page fills half of the frame.

| What the model is given | Page fills the frame | Far |
|---|---|---|
| plain cut along the corners, no model | 15.3 | 15.2 |
| the whole photo | 10.3 | 61.7 |
| the box around the corners, 6% wider | 10.3 | 11.0 (15.9 when the page is turned 25°) |
| the page cut along its corners, then the model | 34.2 | 33.8 |
| **the page cut along corners moved 10% apart, then the model (the app)** | 11.2 | 11.1 (11.0 turned 25°) |

- Flat paper (18 made-up photos of flat scans seen at an angle): the model's page is slightly worse than the plain
  cut (2 to 3 against 0.2). So the app measures how far the model's lines stand off straight ones
  (`UnwarpMath.bow`): flat pages gave 0.002 to 0.008, bent ones 0.008 to 0.029; under 0.01 the plain cut is used.
- The user's corners decide where the page ends (`UnwarpMath.fitted`). Left alone, the model picks the paper's edge
  itself: with a strip of 3% cut off on purpose it brought the strip back on all six photos. So the part of its
  sheet between the user's corners is drawn. With corners well inside the paper (8% to 50% cut off) the model
  often no longer sees the paper's edge, and its corners are 3 to 21% of the picture away from the user's (0.5 to
  1.5% when the corners are the page's). When they are farther than the line, the plain cut is used. The
  line is the room the model is given (4.5%). On the six photos (far) this fit gave 12.1 against 11.6 without it and
  15.2 for the plain cut.
- Kotlin against `reference.py parity` on 4 photos (`UnwarpMathTest`, same model answer): mean difference 0.005 of
  255 per colour, worst 1. ONNX Runtime 1.29 on the JVM gives the same answer from the model file as Python.
- The app on the uln emulator (x86_64, 4 cores, debug build) against `reference.py page` (`PageUnwarpOnDeviceTest`),
  3 pages with the page's own corners: page size within 1 pixel, mean difference 1.2 to 1.8 of 255, the picture
  shifted by 0.5 to 1.0 pixel on a 2600-pixel page. The app shows the model the photo read at half size (always the
  same, whoever asks); with the reference doing the same: 0.4 to 0.9 of 255 and 0.2 to 0.6 pixel. A page with 8%
  trimmed off: 3.8 of 255 and 2.2 pixels (the fit reaches past the model's sheet there and small differences grow).
  The flat page and the part-of-a-page crop got the plain cut on both.
- Emulator times: the model 170 to 500 ms a page (1.4 s for the first, which opens the file), drawing a 1863 x 2600
  page 160 to 260 ms. Memory of the app's process at its highest: 243 MB without the model, 330 MB with it (about
  90 MB more while a page is looked at, 20 MB more while the scan stays open). Not measured on a real phone.

## The check on a device

```bash
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r -d app/build/outputs/apk/debug/app-debug.apk
adb install -r -d app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
# the model into no_backup/scan-uvdoc/uvdoc.onnx and the pages (page-NN.jpg + page-NN.json with "photo" and
# "corners") into files/scan/unwarp-test, both through `adb shell run-as app.getmirza.qalam`
adb shell am instrument -w -e class app.getmirza.qalam.PageUnwarpOnDeviceTest app.getmirza.qalam.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s PageUnwarpTest      # times; the pages are in cache/unwarp-test/
.venv/bin/python reference.py page /tmp/uvdoc-out/uvdoc.onnx page-01.jpg "x y x y x y x y" page-01.ref.png
```
