"""
The app's «صاف‌کردن خودکار خمیدگی» in Python, as the reference for the Kotlin code (UnwarpMath, PageUnwarp).

    python reference.py parity <uvdoc.onnx> <out dir> <picture> ...
        For UnwarpMathTest: per picture `<name>.rgb` (width, height as 32-bit integers, then RGB bytes), `<name>.input`
        (the model's 3x712x488 picture) and `<name>.grid` (its 2x45x31 answer), both 32-bit floats, and
        `<name>.flat.rgb` (the page as the UVDoc demo draws it from that answer; outside the picture its edge repeats
        instead of black).

    python reference.py page <uvdoc.onnx> <photo> "x y x y x y x y" <out.png>
        One page as the app makes it. Corners: top-left, top-right, bottom-right, bottom-left, in photo pixels.
        Prints how bent the model finds the paper. A flat page, and a page where the model sees another page than
        the corners say, is cut the plain way, as in the app.
"""
import struct
import sys
from pathlib import Path

import cv2
import numpy as np
import onnxruntime as ort
import torch
import torch.nn.functional as F

WIDTH, HEIGHT = 488, 712
WIDEN = 1.1
BENT_FROM = 0.01
MAX_SIDE = 2600


def model_input(bgr: np.ndarray, *, resize: bool = True) -> np.ndarray:
    rgb = cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB).astype(np.float32) / 255
    if resize:
        rgb = cv2.resize(rgb, (WIDTH, HEIGHT))  # as demo.py
    return rgb.transpose(2, 0, 1)[None]


def grid_of(session: ort.InferenceSession, bgr: np.ndarray, *, resize: bool = True) -> np.ndarray:
    return session.run(None, {"image": model_input(bgr, resize=resize)})[0][0]


def draw(bgr: np.ndarray, knots_px: np.ndarray, size: tuple[int, int]) -> np.ndarray:
    """utils.bilinear_unwarping of the UVDoc code, with knots in pixels of the picture; size = (width, height)."""
    h, w = bgr.shape[:2]
    knots = np.stack([knots_px[0] / (w - 1) * 2 - 1, knots_px[1] / (h - 1) * 2 - 1]).astype(np.float32)
    image = torch.from_numpy(bgr.astype(np.float32).transpose(2, 0, 1))[None]
    spread = F.interpolate(torch.from_numpy(knots)[None], size=(size[1], size[0]), mode="bilinear", align_corners=True)
    out = F.grid_sample(image, spread.permute(0, 2, 3, 1), align_corners=True, padding_mode="border")
    return np.clip(out[0].numpy().transpose(1, 2, 0) + 0.5, 0, 255).astype(np.uint8)


def bow(k: np.ndarray) -> float:
    """UnwarpMath.bow: k is 2 x rows x columns, in pixels."""
    means = []
    for lines in (np.moveaxis(k, 0, -1), np.moveaxis(k, 0, -1).transpose(1, 0, 2)):
        a, b = lines[:, :1], lines[:, -1:]
        d = b - a
        n = np.linalg.norm(d, axis=-1)
        off = np.abs((lines[..., 0] - a[..., 0]) * d[..., 1] - (lines[..., 1] - a[..., 1]) * d[..., 0]) / n
        means.append(float((off.max(1) / n[:, 0]).mean()))
    return max(means)


def flat_size(k: np.ndarray, max_side: int = MAX_SIDE) -> tuple[int, int]:
    width = np.hypot(np.diff(k[0], axis=1), np.diff(k[1], axis=1)).sum(1).mean()
    height = np.hypot(np.diff(k[0], axis=0), np.diff(k[1], axis=0)).sum(0).mean()
    shrink = min(1.0, max_side / max(width, height))
    return max(1, round(width * shrink)), max(1, round(height * shrink))


def cut_size(c: np.ndarray) -> tuple[int, int]:
    """PageCorners.flatSize."""
    d = lambda i, j: float(np.linalg.norm(c[i] - c[j]))  # noqa: E731
    return max(1, round(max(d(0, 1), d(3, 2)))), max(1, round(max(d(0, 3), d(1, 2))))


def plain_cut(photo: np.ndarray, c: np.ndarray) -> np.ndarray:
    w, h = cut_size(c)
    m = cv2.getPerspectiveTransform(c, np.float32([[0, 0], [w - 1, 0], [w - 1, h - 1], [0, h - 1]]))
    return cv2.warpPerspective(photo, m, (w, h), flags=cv2.INTER_LINEAR)


def at(unit: np.ndarray, s: float, t: float) -> np.ndarray:
    """UnwarpMath.at: the sheet at (s, t) of the flat page; past its edge the last step goes on straight."""
    rows, columns = unit.shape[1:]
    gx, gy = s * (columns - 1), t * (rows - 1)
    i, j = int(np.clip(np.floor(gx), 0, columns - 2)), int(np.clip(np.floor(gy), 0, rows - 2))
    a, b = gx - i, gy - j
    return (unit[:, j, i] * (1 - a) + unit[:, j, i + 1] * a) * (1 - b) + (unit[:, j + 1, i] * (1 - a) + unit[:, j + 1, i + 1] * a) * b


def fitted(unit: np.ndarray, margin: float) -> np.ndarray | None:
    """UnwarpMath.fitted: the sheet made to end at the user's corners; None when the model sees another page."""
    want = np.array([(margin, margin), (1 - margin, margin), (1 - margin, 1 - margin), (margin, 1 - margin)])
    got = np.array([unit[:, 0, 0], unit[:, 0, -1], unit[:, -1, -1], unit[:, -1, 0]])
    if np.abs(got - want).max() > margin:
        return None
    found = []
    for c in range(4):
        p = np.array([0.0 if c in (0, 3) else 1.0, 0.0 if c < 2 else 1.0])
        for _ in range(30):
            p = np.clip(p + (want[c] - at(unit, p[0], p[1])) / (1 - 2 * margin), -0.5, 1.5)
        if not np.linalg.norm(at(unit, p[0], p[1]) - want[c]) < 0.002:
            return None
        found.append(p)
    left, right = (found[0][0] + found[3][0]) / 2, (found[1][0] + found[2][0]) / 2
    top, bottom = (found[0][1] + found[1][1]) / 2, (found[3][1] + found[2][1]) / 2
    rows, columns = unit.shape[1:]
    out = np.zeros_like(unit)
    for r in range(rows):
        for c in range(columns):
            out[:, r, c] = at(unit, left + (right - left) * c / (columns - 1), top + (bottom - top) * r / (rows - 1))
    return out


def page(session: ort.InferenceSession, photo: np.ndarray, corners: np.ndarray) -> tuple[np.ndarray, float]:
    """PageUnwarp.flatten: the flat page and how bent the paper was found."""
    wide = (corners.mean(0) + (corners - corners.mean(0)) * WIDEN).astype(np.float32)
    w2, h2 = WIDTH * 2, HEIGHT * 2
    to_double = cv2.getPerspectiveTransform(wide, np.float32([[0, 0], [w2 - 1, 0], [w2 - 1, h2 - 1], [0, h2 - 1]]))
    double = cv2.warpPerspective(photo, to_double, (w2, h2), flags=cv2.INTER_LINEAR)
    small = cv2.resize(double, (WIDTH, HEIGHT), interpolation=cv2.INTER_AREA)
    unit = (grid_of(session, small, resize=False) + 1) / 2  # 0..1 of the cut
    cw, ch = cut_size(wide)
    in_cut = np.stack([unit[0] * (cw - 1), unit[1] * (ch - 1)])
    bent = bow(in_cut)
    unit = fitted(unit, (1 - 1 / WIDEN) / 2) if bent >= BENT_FROM else None
    if unit is None:  # flat paper, or the model sees another page than the corners say
        return plain_cut(photo, corners), bent
    in_cut = np.stack([unit[0] * (cw - 1), unit[1] * (ch - 1)])
    size = flat_size(in_cut)
    rows, columns = unit.shape[1:]
    fine = F.interpolate(torch.from_numpy(unit.astype(np.float32))[None], size=((rows - 1) * 4 + 1, (columns - 1) * 4 + 1), mode="bilinear", align_corners=True)[0].numpy()
    from_unit = cv2.getPerspectiveTransform(np.float32([[0, 0], [1, 0], [1, 1], [0, 1]]), wide)
    on_photo = cv2.perspectiveTransform(fine.transpose(1, 2, 0).reshape(-1, 1, 2).astype(np.float32), from_unit)
    on_photo = on_photo.reshape(fine.shape[1], fine.shape[2], 2).transpose(2, 0, 1)
    return draw(photo, on_photo, size), bent


def write_rgb(path: Path, bgr: np.ndarray) -> None:
    h, w = bgr.shape[:2]
    path.write_bytes(struct.pack(">ii", w, h) + cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB).tobytes())


def main() -> None:
    mode, model = sys.argv[1], sys.argv[2]
    session = ort.InferenceSession(model, providers=["CPUExecutionProvider"])
    if mode == "parity":
        out = Path(sys.argv[3])
        out.mkdir(parents=True, exist_ok=True)
        for picture in map(Path, sys.argv[4:]):
            bgr = cv2.imread(str(picture))
            h, w = bgr.shape[:2]
            grid = grid_of(session, bgr)
            knots = np.stack([(grid[0] + 1) / 2 * (w - 1), (grid[1] + 1) / 2 * (h - 1)])
            flat = draw(bgr, knots, flat_size(knots))
            write_rgb(out / f"{picture.stem}.rgb", bgr)
            (out / f"{picture.stem}.input").write_bytes(model_input(bgr).astype(">f4").tobytes())
            (out / f"{picture.stem}.grid").write_bytes(grid.astype(">f4").tobytes())
            write_rgb(out / f"{picture.stem}.flat.rgb", flat)
            print(f"{picture.stem}: {w}x{h} -> {flat.shape[1]}x{flat.shape[0]}, bow {bow(knots):.4f}")
    elif mode == "page":
        photo = cv2.imread(sys.argv[3])
        corners = np.float32(sys.argv[4].split()).reshape(4, 2)
        flat, bent = page(session, photo, corners)
        cv2.imwrite(sys.argv[5], flat)
        print(f"bow {bent:.4f}, {flat.shape[1]}x{flat.shape[0]}")
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main()
