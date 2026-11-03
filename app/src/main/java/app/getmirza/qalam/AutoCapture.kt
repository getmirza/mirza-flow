package app.getmirza.qalam

import kotlin.math.hypot

/**
 * «خودکار»: takes the photo by itself once the page box has held still for [holdMs].
 * Pure, so it is unit-tested; the camera screen feeds it every frame.
 *
 * After a photo it waits for a new page: the box must disappear (the page was taken away) or move
 * far from where it was photographed. Otherwise it would photograph the same page again and again.
 */
class AutoCapture(
    private val holdMs: Long = 1000,
    /** Corners may wobble this share of the picture's diagonal and still count as "still". */
    private val stillShare: Float = 0.02f,
    /** A box this far (share of the diagonal) from the last photo is a new page. */
    private val newPageShare: Float = 0.10f,
) {
    private var anchor: List<PagePoint>? = null
    private var anchorSince = 0L
    private var lastTaken: List<PagePoint>? = null

    /**
     * One frame: [corners] of a good page (null when there is none, or it is too far or cut off),
     * in a [width] x [height] picture. Returns how far along the hold is (0..1); exactly 1 means
     * "take the photo now", and is returned once per page.
     */
    fun feed(corners: List<PagePoint>?, width: Int, height: Int, nowMs: Long): Float {
        val diagonal = hypot(width.toFloat(), height.toFloat())
        val taken = lastTaken
        if (taken != null) {
            if (corners == null || farthest(taken, corners) > newPageShare * diagonal) lastTaken = null else return 0f
        }
        if (corners == null) { anchor = null; return 0f }
        val still = anchor?.let { farthest(it, corners) <= stillShare * diagonal } ?: false
        if (!still) { anchor = corners; anchorSince = nowMs; return 0f }
        val progress = ((nowMs - anchorSince).toFloat() / holdMs).coerceIn(0f, 1f)
        if (progress >= 1f) taken(corners)
        return progress
    }

    /** A photo was taken (by hand or by itself) of the page at [corners]: wait for the next page. */
    fun taken(corners: List<PagePoint>?) {
        lastTaken = corners
        anchor = null
    }

    private fun farthest(a: List<PagePoint>, b: List<PagePoint>): Float = a.indices.maxOf { PageCorners.distance(a[it], b[it]) }
}
