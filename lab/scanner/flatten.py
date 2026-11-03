"""Cut the page out of the photo and make it flat (a straight rectangle).

On the phone this is android.graphics.Matrix.setPolyToPoly + Canvas,
no library needed; here OpenCV does the same math.
"""

import cv2
import numpy as np


def _distance(a, b):
    return float(np.hypot(*(a - b)))


def flatten(image_bgr, corners):
    """Return the flat page; corners are tl, tr, br, bl."""
    tl, tr, br, bl = np.asarray(corners, dtype=np.float32)
    width = int(max(_distance(tl, tr), _distance(bl, br)))
    height = int(max(_distance(tl, bl), _distance(tr, br)))
    target = np.array([[0, 0], [width - 1, 0], [width - 1, height - 1], [0, height - 1]],
                      dtype=np.float32)
    matrix = cv2.getPerspectiveTransform(np.array([tl, tr, br, bl]), target)
    return cv2.warpPerspective(image_bgr, matrix, (width, height), flags=cv2.INTER_LINEAR)
