"""Pick a fair sample of public SmartDoc 2015 photos and write a manifest.

SmartDoc 2015 (challenge 1, CC BY 4.0) is 150 short phone videos of
A4 pages on 5 desks, with all 4 corners marked by hand in every frame.
We take one random frame per video: 5 desks x 30 pages = 150 photos.

These are NOT the owner's photos; they only build and sanity-check the lab.

usage: python make_smartdoc_set.py <smartdoc dir> <out manifest.csv>
"""

import csv
import gzip
import random
import sys
from collections import defaultdict


def main(smartdoc_dir, out_path, seed=7):
    by_video = defaultdict(list)
    with gzip.open(f"{smartdoc_dir}/metadata.csv.gz", "rt") as f:
        for row in csv.DictReader(f):
            by_video[row["bg_name"], row["model_name"]].append(row)

    rng = random.Random(seed)
    with open(out_path, "w", newline="") as f:
        out = csv.writer(f)
        out.writerow(["image", "group", "tl_x", "tl_y", "tr_x", "tr_y",
                      "br_x", "br_y", "bl_x", "bl_y"])
        for (background, model), rows in sorted(by_video.items()):
            row = rng.choice(rows)
            group = f"{background}/{model.rstrip('0123456789')}"
            out.writerow([f"{smartdoc_dir}/{row['image_path']}", group]
                         + [row[k] for k in ("tl_x", "tl_y", "tr_x", "tr_y",
                                             "br_x", "br_y", "bl_x", "bl_y")])
    print(f"wrote {len(by_video)} photos to {out_path}")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
