"""Pick public MIDV-500 photos of one document and write a manifest.

MIDV-500 films ID documents in 5 situations with 2 phones; corners are marked
by hand. We skip "P" (document partly outside the photo) and take 5 frames
from each remaining clip: C clutter, H in hand, K on a keyboard, T on a table.

Warning: the DocAligner model was trained on MIDV-500, so this set only
tests the OpenCV approach fairly.

usage: python make_midv_set.py <midv document dir> <out manifest.csv>
"""

import csv
import json
import os
import sys

from edges_opencv import order_corners

SITUATIONS = {"C": "clutter", "H": "hand", "K": "keyboard", "T": "table"}
FRAMES = ("01", "07", "13", "19", "25")


def main(doc_dir, out_path):
    name = os.path.basename(doc_dir.rstrip("/"))
    count = 0
    with open(out_path, "w", newline="") as f:
        out = csv.writer(f)
        out.writerow(["image", "group", "tl_x", "tl_y", "tr_x", "tr_y",
                      "br_x", "br_y", "bl_x", "bl_y"])
        for clip in sorted(os.listdir(f"{doc_dir}/images")):
            if not os.path.isdir(f"{doc_dir}/images/{clip}") or clip[0] not in SITUATIONS:
                continue
            for frame in FRAMES:
                stem = f"{clip}{name[:2]}_{frame}"
                with open(f"{doc_dir}/ground_truth/{clip}/{stem}.json") as g:
                    quad = order_corners(json.load(g)["quad"])
                out.writerow([f"{doc_dir}/images/{clip}/{stem}.tif",
                              f"{name}/{SITUATIONS[clip[0]]}"]
                             + [round(float(v), 1) for v in quad.ravel()])
                count += 1
    print(f"wrote {count} photos to {out_path}")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
