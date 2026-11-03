# Scanner lab (step 10a)

Measures page-corner finding and page flattening before any camera UI is built.
Persian reading guide: `docs/design/APP_STEP10A_READING_GUIDE.md` in the mirza repo.

Runs on the server (uln), never on the Mac. Setup used there:

```bash
cd ~/Projects/mirza/qalam-scanner
uv venv .venv
uv pip install --python .venv/bin/python opencv-python-headless numpy shapely onnxruntime \
  docaligner-docsaid ai-edge-litert onnx onnx2tf tensorflow onnxsim onnx_graphsurgeon sng4onnx psutil tf_keras
```

| File | What it is |
|---|---|
| `edges_opencv.py` | approach A: plain OpenCV (edges, four-cornered shapes, side check, side snap) |
| `edges_litert.py` | approach B as the app would run it: DocAligner model on LiteRT |
| `edges_model.py` | approach B through the original DocAligner package (reference only) |
| `flatten.py` | cut out and straighten the page |
| `bench.py` | runs approaches on a manifest, writes `results.csv` + failure pictures |
| `make_smartdoc_set.py`, `make_midv_set.py` | manifests from the public sets |
| `make_marking_page.py` | one HTML page to mark corners of new photos by hand |
| `convert_model.py` | makes the DocAligner model LiteRT-friendly (then `onnx2tf`) |

Model file for the app: `onnx2tf -i lcnet100_noeinsum.onnx -o out -ois img:1,3,256,256`
→ `out/lcnet100_noeinsum_float32.tflite` (4.8 MB). Only float32 works: the
8-bit version finds nothing, and the float16 one needs half-precision hardware.

```bash
.venv/bin/python lab/scanner/bench.py smartdoc150.csv out/sd opencv models/docaligner_lcnet100.tflite
THREADS=4 .venv/bin/python lab/scanner/bench.py midv40.csv out/midv models/docaligner_lcnet100.tflite
```

The app ships a half-size copy (`app/src/main/assets/scanner/page_corners.tflite`, 2.5 MB):
`fp16_weights.py <onnx2tf out dir> docaligner_lcnet100.tflite page_corners.tflite` stores the
weights as float16 (LiteRT's standard form, arithmetic stays float32). Same corners on all 190
public photos.
