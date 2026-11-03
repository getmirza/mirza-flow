"""Build one self-contained HTML page for marking page corners by hand.

Open the page in any browser, click the 4 corners of the page in each photo
(any order; a magnifier helps), press N for the next photo. The box at the
bottom fills with manifest lines (photo, group, 8 numbers) to paste into a
manifest .csv for bench.py. Photos are embedded (shrunk to 1400 px), so the
page needs no server and no internet; marks are scaled back to full size.

Group = the photo's file name before the first "_" (e.g. receipt_03.jpg ->
receipt), so name photos by kind for per-kind results.

usage: python make_marking_page.py <photo dir> <out.html>
"""

import base64
import json
import os
import sys

import cv2

SHOW_SIZE = 1400

PAGE = """<!doctype html><meta charset="utf-8"><title>Mark corners</title>
<style>
 body{font:14px sans-serif;margin:12px;background:#f5f5f5}
 #wrap{position:relative;display:inline-block}
 canvas{max-width:95vw;max-height:78vh;cursor:crosshair;background:#fff}
 #lens{position:fixed;right:12px;top:12px;width:220px;height:220px;border:2px solid #333;
       border-radius:50%;pointer-events:none}
 textarea{width:95vw;height:120px;font:12px monospace}
</style>
<div id="info"></div>
<div id="wrap"><canvas id="c"></canvas></div><canvas id="lens" width="220" height="220"></canvas>
<p>Click the 4 page corners. U = undo, N = next, P = previous.</p>
<textarea id="out" readonly></textarea>
<script>
const photos = __PHOTOS__;
const marks = photos.map(() => []);
let at = 0, img = new Image();
const c = document.getElementById('c'), g = c.getContext('2d');
const lens = document.getElementById('lens'), lg = lens.getContext('2d');
function show() {
  img = new Image();
  img.onload = draw;
  img.src = photos[at].data;
}
function draw() {
  c.width = img.width; c.height = img.height;
  g.drawImage(img, 0, 0);
  const m = marks[at];
  g.strokeStyle = 'red'; g.fillStyle = 'red'; g.lineWidth = 3;
  m.forEach(p => { g.beginPath(); g.arc(p[0], p[1], 6, 0, 7); g.fill(); });
  if (m.length === 4) { g.beginPath(); order(m).forEach((p, i) => i ? g.lineTo(...p) : g.moveTo(...p)); g.closePath(); g.stroke(); }
  document.getElementById('info').textContent =
    `${at + 1} / ${photos.length}: ${photos[at].name} — ${m.length}/4 corners`;
  writeOut();
}
function order(m) {  // tl, tr, br, bl
  const cx = m.reduce((s, p) => s + p[0], 0) / 4, cy = m.reduce((s, p) => s + p[1], 0) / 4;
  const pts = [...m].sort((a, b) => Math.atan2(a[1] - cy, a[0] - cx) - Math.atan2(b[1] - cy, b[0] - cx));
  let s = 0; pts.forEach((p, i) => { if (p[0] + p[1] < pts[s][0] + pts[s][1]) s = i; });
  return pts.slice(s).concat(pts.slice(0, s));
}
function writeOut() {
  const lines = ['image,group,tl_x,tl_y,tr_x,tr_y,br_x,br_y,bl_x,bl_y'];
  photos.forEach((ph, i) => {
    if (marks[i].length !== 4) return;
    const nums = order(marks[i]).flat().map(v => (v / ph.scale).toFixed(1));
    lines.push([ph.name, ph.group, ...nums].join(','));
  });
  document.getElementById('out').value = lines.join('\\n');
}
function pos(e) {
  const r = c.getBoundingClientRect();
  return [(e.clientX - r.left) * c.width / r.width, (e.clientY - r.top) * c.height / r.height];
}
c.onclick = e => { if (marks[at].length < 4) { marks[at].push(pos(e)); draw(); } };
c.onmousemove = e => {
  const [x, y] = pos(e);
  lg.imageSmoothingEnabled = false;
  lg.clearRect(0, 0, 220, 220);
  lg.drawImage(img, x - 27, y - 27, 55, 55, 0, 0, 220, 220);
  lg.strokeStyle = 'red'; lg.beginPath(); lg.moveTo(110, 0); lg.lineTo(110, 220);
  lg.moveTo(0, 110); lg.lineTo(220, 110); lg.stroke();
};
document.onkeydown = e => {
  const k = e.key.toLowerCase();
  if (k === 'u') { marks[at].pop(); draw(); }
  if (k === 'n' && at < photos.length - 1) { at++; show(); }
  if (k === 'p' && at > 0) { at--; show(); }
};
show();
</script>
"""


def main(photo_dir, out_path):
    photos = []
    for name in sorted(os.listdir(photo_dir)):
        image = cv2.imread(os.path.join(photo_dir, name))
        if image is None:
            continue
        scale = min(1.0, SHOW_SIZE / max(image.shape[:2]))
        small = cv2.resize(image, None, fx=scale, fy=scale, interpolation=cv2.INTER_AREA)
        _, jpeg = cv2.imencode(".jpg", small, [cv2.IMWRITE_JPEG_QUALITY, 85])
        photos.append({"name": os.path.join(photo_dir, name), "group": name.split("_")[0],
                       "scale": scale,
                       "data": "data:image/jpeg;base64," + base64.b64encode(jpeg).decode()})
    with open(out_path, "w") as f:
        f.write(PAGE.replace("__PHOTOS__", json.dumps(photos)))
    print(f"{len(photos)} photos -> {out_path}")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
