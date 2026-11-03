"""Approach B as the app would run it: the DocAligner model on LiteRT.

LiteRT (formerly TensorFlow Lite) is Google's small on-device runtime:
about 3 MB for arm64, against 16 MB for ONNX Runtime and 19 MB for OpenCV.
The model was converted once with onnx2tf (see the reading guide).

Everything around the model is plain arithmetic, so the Kotlin version is a
line-by-line copy of this file:
  1. stretch the photo to 256x256, colours in 0..1 (blue, green, red order);
  2. the model returns 4 small heat maps, one per corner;
  3. in each map keep the pixels hotter than 0.3, take the biggest connected
     patch, and use its weighted centre as the corner;
  4. scale the 4 points back to the photo's size;
  5. nothing found? try once more with a black border around the photo.
"""

import cv2
import numpy as np
from ai_edge_litert.interpreter import Interpreter
from edges_opencv import order_corners

INPUT_SIZE = 256
HEAT_THRESHOLD = 0.3
RETRY_BORDER = 0.10  # share of width/height added on each side for the second try


class LiteRTDetector:
    def __init__(self, model_path, threads=1):
        self.interpreter = Interpreter(model_path=model_path, num_threads=threads)
        self.interpreter.allocate_tensors()
        self.input_index = self.interpreter.get_input_details()[0]["index"]
        self.output_index = self.interpreter.get_output_details()[0]["index"]

    def heatmaps(self, image_bgr):
        """Run the model; returns an array of shape (4, H, W)."""
        small = cv2.resize(image_bgr, (INPUT_SIZE, INPUT_SIZE), interpolation=cv2.INTER_LINEAR)
        tensor = (small.astype(np.float32) / 255.0)[None]  # 1 x 256 x 256 x 3
        self.interpreter.set_tensor(self.input_index, tensor)
        self.interpreter.invoke()
        output = self.interpreter.get_tensor(self.output_index)[0]  # H x W x 4
        return np.transpose(output, (2, 0, 1))

    def find_corners(self, image_bgr):
        """Return 4 corners (tl, tr, br, bl) in full-photo pixels, or None.

        If a corner sits on (or just past) the photo's edge, the model often
        finds nothing. Then we try once more with a black border around the
        photo, so that corner lands inside the picture the model sees.
        """
        corners = self._find(image_bgr)
        if corners is not None:
            return corners
        height, width = image_bgr.shape[:2]
        pad_x, pad_y = int(width * RETRY_BORDER), int(height * RETRY_BORDER)
        framed = cv2.copyMakeBorder(image_bgr, pad_y, pad_y, pad_x, pad_x,
                                    cv2.BORDER_CONSTANT, value=(0, 0, 0))
        corners = self._find(framed)
        if corners is None:
            return None
        return corners - np.array([pad_x, pad_y], np.float32)

    def _find(self, image_bgr):
        height, width = image_bgr.shape[:2]
        points = []
        for heat in self.heatmaps(image_bgr):
            point = _hottest_patch_centre(heat)
            if point is None:
                return None
            scale_x = width / heat.shape[1]
            scale_y = height / heat.shape[0]
            points.append(((point[0] + 0.5) * scale_x, (point[1] + 0.5) * scale_y))
        return order_corners(points)


def _hottest_patch_centre(heat):
    """Weighted centre of the biggest patch hotter than the threshold."""
    mask = (heat > HEAT_THRESHOLD).astype(np.uint8)
    count, labels, stats, _ = cv2.connectedComponentsWithStats(mask, connectivity=8)
    if count < 2:  # label 0 is the background
        return None
    biggest = 1 + int(np.argmax(stats[1:, cv2.CC_STAT_AREA]))
    ys, xs = np.nonzero(labels == biggest)
    weights = heat[ys, xs]
    return float(np.sum(xs * weights) / weights.sum()), float(np.sum(ys * weights) / weights.sum())
