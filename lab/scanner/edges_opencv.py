"""Approach A: find the four corners of a page with plain OpenCV.

This mirrors what the app will do with OpenCV for Android (arm64 only):
the same function names exist there (Imgproc.Canny, Imgproc.findContours, ...).

Idea in three lines:
1. shrink the photo and draw its strong edges in a few different ways;
2. collect every closed shape that simplifies to four corners;
3. keep only shapes whose four sides really lie on edges, and pick the biggest.
"""

import cv2
import numpy as np

# The photo is shrunk so its long side is this many pixels before searching.
# Small = fast; the camera preview in the app will use the same size.
WORK_SIZE = 480

# A page must cover at least this share of the photo, and not the whole photo.
# (Far-away pages are allowed; the camera screen will say "closer" anyway.)
MIN_AREA_SHARE = 0.03
MAX_AREA_SHARE = 0.98

# Each side must lie on drawn edges for at least this share of its length.
MIN_SIDE_SUPPORT = 0.60


def order_corners(points):
    """Return 4 points as top-left, top-right, bottom-right, bottom-left."""
    pts = np.asarray(points, dtype=np.float32).reshape(4, 2)
    center = pts.mean(axis=0)
    angles = np.arctan2(pts[:, 1] - center[1], pts[:, 0] - center[0])
    pts = pts[np.argsort(angles)]  # clockwise on screen, starting anywhere
    start = int(np.argmin(pts.sum(axis=1)))  # top-left has the smallest x+y
    return np.roll(pts, -start, axis=0)


# Edge strictness (Canny's two thresholds), from strict to loose.
# A white page on light wood has faint edges, so the loose ones matter.
EDGE_LEVELS = ((60, 160), (25, 75), (10, 30))


def _edge_maps(small_bgr):
    """Return a few black-and-white edge pictures, plus the one used to check sides.

    One setting never fits every photo: a white page on a white desk has
    weak edges, a page on a wooden desk has many. We try several.
    """
    gray = cv2.GaussianBlur(cv2.cvtColor(small_bgr, cv2.COLOR_BGR2GRAY), (5, 5), 0)
    # Colour strength: a white page on a coloured desk stands out here.
    saturation = cv2.GaussianBlur(cv2.cvtColor(small_bgr, cv2.COLOR_BGR2HSV)[:, :, 1], (5, 5), 0)
    kernel = np.ones((3, 3), np.uint8)
    maps = []
    for channel in (gray, saturation):
        for low, high in EDGE_LEVELS:
            edges = cv2.Canny(channel, low, high)
            maps.append(cv2.morphologyEx(edges, cv2.MORPH_CLOSE, kernel, iterations=2))
    # Sides are checked on the middle level of both channels, a little thickened.
    check = cv2.dilate(maps[1] | maps[4], np.ones((5, 5), np.uint8))
    # A page is usually brighter than what is around it.
    _, bright = cv2.threshold(gray, 0, 255, cv2.THRESH_BINARY + cv2.THRESH_OTSU)
    maps.append(cv2.morphologyEx(bright, cv2.MORPH_OPEN, kernel, iterations=2))
    return maps, check
    # A page is usually brighter than what is around it.
    _, bright = cv2.threshold(gray, 0, 255, cv2.THRESH_BINARY + cv2.THRESH_OTSU)


def _quads(binary, min_area, max_area):
    """Every convex four-cornered shape in a black-and-white picture."""
    contours, _ = cv2.findContours(binary, cv2.RETR_LIST, cv2.CHAIN_APPROX_SIMPLE)
    contours = sorted(contours, key=cv2.contourArea, reverse=True)[:12]
    for contour in contours:
        hull = cv2.convexHull(contour)
        area = cv2.contourArea(hull)
        if area < min_area:
            break
        if area > max_area:
            continue
        perimeter = cv2.arcLength(hull, True)
        # Try a few simplification strengths until exactly 4 corners remain.
        for share in (0.02, 0.03, 0.05, 0.08):
            quad = cv2.approxPolyDP(hull, share * perimeter, True)
            if len(quad) == 4 and cv2.isContourConvex(quad):
                yield quad.reshape(4, 2).astype(np.float32)
                break


def _side_support(quad, edges):
    """Weakest side: share of its points that sit on an edge (0..1)."""
    height, width = edges.shape
    weakest = 1.0
    for i in range(4):
        start, end = quad[i], quad[(i + 1) % 4]
        steps = max(2, int(np.hypot(*(end - start)) / 2))
        t = np.linspace(0.0, 1.0, steps)[:, None]
        points = np.rint(start + t * (end - start)).astype(int)
        xs = np.clip(points[:, 0], 0, width - 1)
        ys = np.clip(points[:, 1], 0, height - 1)
        weakest = min(weakest, float(np.mean(edges[ys, xs] > 0)))
    return weakest


# Final crop only: sides are snapped to the real edge on a copy this large,
# searching this many pixels on each side of the rough line.
REFINE_SIZE = 1280
REFINE_BAND = 6


def _line_through(points):
    """Best straight line through edge points, as (point, direction)."""
    vx, vy, x0, y0 = cv2.fitLine(points, cv2.DIST_HUBER, 0, 0.01, 0.01).ravel()
    return np.array([x0, y0]), np.array([vx, vy])


def _crossing(line_a, line_b):
    """Point where two lines cross, or None if they are parallel."""
    (p, r), (q, s) = line_a, line_b
    cross = r[0] * s[1] - r[1] * s[0]
    if abs(cross) < 1e-6:
        return None
    t = ((q - p)[0] * s[1] - (q - p)[1] * s[0]) / cross
    return p + t * r


def refine_corners(image_bgr, corners):
    """Snap each side of a rough page outline onto the nearest real edge.

    The search runs on a shrunken photo, so corners can be a few pixels off.
    For each side we take the edge pixels in a thin band around it (skipping
    the ends, where the other sides are), fit a straight line, and use the
    crossings of the four new lines as corners. If anything looks wrong we
    keep the rough corners.
    """
    height, width = image_bgr.shape[:2]
    scale = min(1.0, REFINE_SIZE / max(height, width))
    big = cv2.resize(image_bgr, None, fx=scale, fy=scale, interpolation=cv2.INTER_AREA)
    gray = cv2.GaussianBlur(cv2.cvtColor(big, cv2.COLOR_BGR2GRAY), (3, 3), 0)
    edges = cv2.Canny(gray, 25, 75)
    rough = np.asarray(corners, np.float32) * scale

    lines = []
    for i in range(4):
        start, end = rough[i], rough[(i + 1) % 4]
        length = float(np.hypot(*(end - start)))
        band = np.zeros(edges.shape, np.uint8)
        inner_start = start + 0.1 * (end - start)
        inner_end = start + 0.9 * (end - start)
        cv2.line(band, tuple(map(int, inner_start)), tuple(map(int, inner_end)),
                 255, 2 * REFINE_BAND)
        ys, xs = np.nonzero(edges & band)
        if len(xs) < 0.3 * length:
            return corners  # this side has too little edge to trust
        lines.append(_line_through(np.column_stack([xs, ys]).astype(np.float32)))

    refined = []
    for i in range(4):
        point = _crossing(lines[i - 1], lines[i])  # side before and side after corner i
        if point is None or np.hypot(*(point - rough[i])) > 3 * REFINE_BAND:
            return corners
        refined.append(point)
    return order_corners(np.array(refined) / scale)


def find_corners(image_bgr, refine=True):
    """Return 4 corners (tl, tr, br, bl) in full-photo pixels, or None.

    refine=False is the fast path for the live camera box;
    refine=True adds the final snap used for the saved crop.
    """
    height, width = image_bgr.shape[:2]
    scale = WORK_SIZE / max(height, width)
    small = cv2.resize(image_bgr, None, fx=scale, fy=scale, interpolation=cv2.INTER_AREA)
    image_area = small.shape[0] * small.shape[1]
    maps, all_edges = _edge_maps(small)

    best, best_area = None, 0.0
    for binary in maps:
        for quad in _quads(binary, MIN_AREA_SHARE * image_area, MAX_AREA_SHARE * image_area):
            area = cv2.contourArea(quad)
            if area > best_area and _side_support(quad, all_edges) >= MIN_SIDE_SUPPORT:
                best, best_area = quad, area
    if best is None:
        return None
    corners = order_corners(best / scale)
    return refine_corners(image_bgr, corners) if refine else corners
