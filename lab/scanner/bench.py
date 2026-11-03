"""Measure page-corner finding on a set of photos with hand-marked corners.

For every photo and every approach it writes one line to results.csv:
  found      did the approach return four corners at all
  iou        overlap of found page and true page (1.0 = identical)
  corner_err worst corner distance, as a share of the page diagonal
  ok         iou >= OK_IOU  ("cropped right without touching")
  live_ms    time to find corners on one camera-preview frame (640x480);
             this decides how smoothly the blue box follows the page
  crop_ms    time to find, snap and flatten on a full 12-megapixel photo;
             this is the wait after pressing the shutter

and prints a short summary per approach and per group of photos.
Failed photos get a picture in overlays/ (green = truth, red = found).

All timing is on ONE server core. A mid-range phone core is slower;
see the reading guide for how we convert.

usage: python bench.py <manifest.csv> <out dir> [approach ...]
approaches: opencv, lcnet100, fastvit_t8 (original package), or a path to a .tflite file
(THREADS=n sets LiteRT threads, default 1)
"""

import csv
import os
import statistics
import sys
import time
from collections import defaultdict

import cv2
import edges_opencv
import numpy as np
from flatten import flatten
from shapely.geometry import Polygon

OK_IOU = 0.95
PREVIEW_SIZE = (640, 480)  # what the camera preview gives the app each frame
PHOTO_SIZE = (4000, 3000)  # a typical 12 MP phone photo


def load_manifest(path):
    with open(path) as f:
        for row in csv.DictReader(f):
            values = [float(row[k]) for k in ("tl_x", "tl_y", "tr_x", "tr_y",
                                              "br_x", "br_y", "bl_x", "bl_y")]
            yield row["image"], row["group"], np.array(values, np.float32).reshape(4, 2)


def iou(quad_a, quad_b):
    a, b = Polygon(quad_a), Polygon(quad_b)
    if not (a.is_valid and b.is_valid):
        return 0.0
    union = a.union(b).area
    return a.intersection(b).area / union if union else 0.0


def corner_error(found, truth):
    diagonal = float(np.hypot(*(truth[2] - truth[0])))
    return float(np.max(np.hypot(*(found - truth).T))) / diagonal


def make_detector(name):
    """Return (live, final): the camera-box path and the saved-crop path."""
    if name == "opencv":
        return (lambda image: edges_opencv.find_corners(image, refine=False),
                edges_opencv.find_corners)
    if name.endswith(".tflite"):  # a converted model file, run as the app would
        from edges_litert import LiteRTDetector
        detector = LiteRTDetector(name, threads=int(os.environ.get("THREADS", "1")))
        return detector.find_corners, detector.find_corners
    from edges_model import ModelDetector  # the original package, for reference
    detector = ModelDetector(name)
    return detector.find_corners, detector.find_corners


def timed(function, *args):
    start = time.perf_counter()
    result = function(*args)
    return result, (time.perf_counter() - start) * 1000


def draw_overlay(image, truth, found, path):
    picture = image.copy()
    cv2.polylines(picture, [truth.astype(np.int32)], True, (0, 200, 0), 4)
    if found is not None:
        cv2.polylines(picture, [found.astype(np.int32)], True, (0, 0, 255), 4)
    scale = 960 / max(picture.shape[:2])
    cv2.imwrite(path, cv2.resize(picture, None, fx=scale, fy=scale))


def measure(image, truth, live, final):
    preview = cv2.resize(image, PREVIEW_SIZE, interpolation=cv2.INTER_AREA)
    _, live_ms = timed(live, preview)

    found = final(image)  # accuracy is judged on the original photo
    row = {"found": found is not None, "iou": 0.0, "corner_err": 1.0, "ok": False,
           "live_ms": round(live_ms, 1), "crop_ms": ""}
    if found is not None:
        row["iou"] = round(iou(found, truth), 4)
        row["corner_err"] = round(corner_error(found, truth), 4)
        row["ok"] = row["iou"] >= OK_IOU
        photo = cv2.resize(image, PHOTO_SIZE, interpolation=cv2.INTER_LINEAR)
        start = time.perf_counter()
        corners = final(photo)
        if corners is not None:
            flatten(photo, corners)
        row["crop_ms"] = round((time.perf_counter() - start) * 1000, 1)
    return found, row


def run(manifest, out_dir, approaches):
    cv2.setNumThreads(1)  # one core, closer to a phone's budget for this work
    os.makedirs(f"{out_dir}/overlays", exist_ok=True)
    # Short label per approach: a model file path becomes its file name.
    detectors = {os.path.basename(name).removesuffix(".tflite"): make_detector(name)
                 for name in approaches}
    rows = []
    for index, (image_path, group, truth) in enumerate(load_manifest(manifest)):
        image = cv2.imread(image_path)
        for name, (live, final) in detectors.items():
            found, row = measure(image, truth, live, final)
            rows.append({"index": index, "image": image_path, "group": group,
                         "approach": name, **row})
            if not row["ok"]:
                draw_overlay(image, truth, found, f"{out_dir}/overlays/{name}_{index:03d}.jpg")

    with open(f"{out_dir}/results.csv", "w", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)
    print_summary(rows)


def print_summary(rows):
    by_approach = defaultdict(list)
    for row in rows:
        by_approach[row["approach"]].append(row)
    for name, items in by_approach.items():
        ok = sum(r["ok"] for r in items)
        found = sum(r["found"] for r in items)
        live_ms = statistics.median(r["live_ms"] for r in items)
        crop = [r["crop_ms"] for r in items if r["crop_ms"] != ""]
        print(f"\n== {name}: ok {ok}/{len(items)} ({100 * ok / len(items):.0f}%), "
              f"found {found}/{len(items)}, median iou "
              f"{statistics.median(r['iou'] for r in items):.3f}, "
              f"live {live_ms:.1f} ms/frame (~{1000 / live_ms:.0f} fps), "
              f"crop 12MP {statistics.median(crop) if crop else 0:.0f} ms "
              f"(slowest {max(crop) if crop else 0:.0f} ms)  "
              f"[server, model threads={os.environ.get('THREADS', '1')}]")
        groups = defaultdict(list)
        for r in items:
            groups[r["group"]].append(r["ok"])
        for group, oks in sorted(groups.items()):
            print(f"   {group:28s} {sum(oks):3d}/{len(oks)}")


if __name__ == "__main__":
    run(sys.argv[1], sys.argv[2], sys.argv[3:] or ["opencv"])
