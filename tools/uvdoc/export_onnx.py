"""
Makes uvdoc.onnx for the app from the official UVDoc weights.

    python export_onnx.py <UVDoc checkout> <out dir> [picture ...]

<UVDoc checkout>: https://github.com/tanguymagne/UVDoc at commit 4c9b82b537057aff2526e6dd118a847cdd072e82
(`model.py` and `model/best_model.pkl`). Each picture given is run through PyTorch and through both ONNX files with
ONNX Runtime; the grids must agree, or the file is not kept.

Both files take 1x3x712x488 RGB in 0..1 and give the 1x2x45x31 grid of the 2D head: for every point of the flat page,
where it is on the picture, x then y in -1..1 (`torch.nn.functional.grid_sample`, align_corners=True). The 3D head is
only for training and is left out.

- `uvdoc.fp32.onnx`: the weights as they are (32 MB).
- `uvdoc.onnx`, the app's file: the same weights stored as 16-bit floats and widened again when the file is opened
  (16 MB). The arithmetic stays 32-bit, so it runs on any phone.
"""
import hashlib
import sys
from pathlib import Path

import cv2
import numpy as np
import onnx
import onnxruntime as ort
import torch
from onnx import TensorProto, helper, numpy_helper

WIDTH, HEIGHT = 488, 712  # utils.IMG_SIZE of the UVDoc code
# Of a grid that spans 2.0. On a 2600-pixel page: 1e-5 is a hundredth of a pixel, 2e-4 a quarter of a pixel.
EXACT = 1e-5
SMALL = 2e-4


def load(checkout: Path) -> torch.nn.Module:
    sys.path.insert(0, str(checkout))
    from model import UVDocnet  # noqa: PLC0415

    net = UVDocnet(num_filter=32, kernel_size=5)
    state = torch.load(checkout / "model" / "best_model.pkl", map_location="cpu", weights_only=True)
    net.load_state_dict(state["model_state"])
    return net.eval()


class Grid2D(torch.nn.Module):
    def __init__(self, net: torch.nn.Module) -> None:
        super().__init__()
        self.net = net

    def forward(self, image: torch.Tensor) -> torch.Tensor:
        return self.net(image)[0]


def model_input(picture: Path) -> np.ndarray:
    """As demo.py: RGB, 0..1, resized to 488x712 (bilinear)."""
    rgb = cv2.cvtColor(cv2.imread(str(picture)), cv2.COLOR_BGR2RGB).astype(np.float32) / 255
    return cv2.resize(rgb, (WIDTH, HEIGHT)).transpose(2, 0, 1)[None]


def half_weights(source: Path, target: Path) -> None:
    """Stores every large 32-bit weight as 16-bit, with a Cast back to 32-bit in front of it."""
    model = onnx.load(str(source))
    casts = []
    for weight in model.graph.initializer:
        values = numpy_helper.to_array(weight)
        if values.dtype != np.float32 or values.size <= 64:
            continue
        name = weight.name
        weight.CopyFrom(numpy_helper.from_array(values.astype(np.float16), f"{name}_f16"))
        casts.append(helper.make_node("Cast", [f"{name}_f16"], [name], to=TensorProto.FLOAT))
    for cast in reversed(casts):
        model.graph.node.insert(0, cast)
    onnx.checker.check_model(model)
    onnx.save(model, str(target))


def check(target: Path, inputs: list[np.ndarray], wanted: list[np.ndarray], names: list[str], tolerance: float) -> None:
    session = ort.InferenceSession(str(target), providers=["CPUExecutionProvider"])
    worst = 0.0
    for name, x, want in zip(names, inputs, wanted):
        got = session.run(None, {"image": x})[0]
        diff = float(np.abs(want - got).max())
        worst = max(worst, diff)
        print(f"{target.name} {name}: grid {got.shape}, largest difference from PyTorch {diff:.2e}")
    if worst > tolerance:
        target.unlink()
        sys.exit(f"{target.name} does not match PyTorch ({worst:.2e} > {tolerance})")
    digest = hashlib.sha256(target.read_bytes()).hexdigest()
    target.with_name(target.name + ".sha256").write_text(f"{digest}  {target.name}\n")
    print(f"{target}: {target.stat().st_size} bytes, sha256 {digest}")


def main() -> None:
    checkout, out_dir = Path(sys.argv[1]), Path(sys.argv[2])
    pictures = [Path(p) for p in sys.argv[3:]]
    out_dir.mkdir(parents=True, exist_ok=True)
    # eval() on the wrapper too: exporting a wrapper left in training mode puts the whole network back into
    # training mode afterwards, and a comparison run after that would use (and spoil) the batch statistics.
    net = Grid2D(load(checkout)).eval()
    inputs = [model_input(p) for p in pictures]
    with torch.no_grad():
        wanted = [net(torch.from_numpy(x)).numpy() for x in inputs]
    names = [p.name for p in pictures]
    full = out_dir / "uvdoc.fp32.onnx"
    torch.onnx.export(
        net, torch.zeros(1, 3, HEIGHT, WIDTH), str(full), opset_version=17, dynamo=False,
        input_names=["image"], output_names=["grid"], do_constant_folding=True,
    )
    check(full, inputs, wanted, names, EXACT)
    small = out_dir / "uvdoc.onnx"
    half_weights(full, small)
    check(small, inputs, wanted, names, SMALL)


if __name__ == "__main__":
    main()
