"""Approach B: find the four corners with a small trained model (DocAligner).

DocAligner (DocsaidLab, Apache-2.0) looks at a 256x256 copy of the photo and
draws one "heat map" per corner; the hottest spot is the corner.
In the app it would run with ONNX Runtime for Android.
"""

import docaligner
import numpy as np
from edges_opencv import order_corners

# name -> (model type, model setting) as DocAligner calls them
MODELS = {
    "lcnet100": (docaligner.ModelType.heatmap, "lcnet100"),  # 4.8 MB
    "fastvit_t8": (docaligner.ModelType.heatmap, "fastvit_t8"),  # 13 MB
}


class ModelDetector:
    def __init__(self, name):
        model_type, setting = MODELS[name]
        # One core, the same budget the OpenCV approach gets in bench.py.
        one_core = {"intra_op_num_threads": 1, "inter_op_num_threads": 1}
        self.aligner = docaligner.DocAligner(model_type=model_type, model_cfg=setting,
                                             session_option=one_core)

    def find_corners(self, image_bgr):
        """Return 4 corners (tl, tr, br, bl) in full-photo pixels, or None."""
        polygon = self.aligner(img=image_bgr, do_center_crop=False)
        if polygon is None or len(polygon) != 4:
            return None
        return order_corners(np.asarray(polygon, dtype=np.float32))
