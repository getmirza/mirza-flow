package app.getmirza.keyboard.full

import com.anysoftkeyboard.gesturetyping.GestureTypingDetector

/**
 * Mirza's swipe ranking (plan WP A7, spec پ۶): the swipe decoder ranks its best candidates again by how well the
 * finger's path covers each of their letters in order (GestureTypingDetector.coverageDistance). Values from the
 * typing bench sweep of 26 Nov 2026 (keyboard/TYPING_BENCH.md, "Work package A7"): every swipe number went up.
 */
object MirzaSwipeRanking {
    /** Weight of a letter's uncovered distance (px) against the path distance. */
    const val COVERAGE_FACTOR = 8.0

    /** A path point within 1.5 halves of the key's smaller side covers the letter. */
    const val COVERAGE_TOLERANCE = 1.5

    /**
     * Step 2 (owner, 6 Dec 2026): weight of the whole-path shape distance (px per point). Sweep on the 200-word swipe
     * list (freq 1.5, free 0.2): exact top 1 90.5 to 93.5, moved top 1 79.3 to 85.0; 8 to 32 are the same plateau.
     */
    const val SHAPE_FACTOR = 16.0

    /** A path point within 0.2 of the key's smaller side of the word's path costs nothing. */
    const val SHAPE_FREE = 0.2

    /**
     * Rust decoder only (owner, 14 Dec 2026: fewer clicks, MAP scoring). A word corner the finger skipped costs this
     * many px instead of rejecting the word, and word frequency counts as a log prior. swipe-core/tests/clicks.rs on
     * 5 noise modes x 200 frequent + 500 rarer words: clicks per word summed 4.22 to 1.91 (frequent), 6.64 to 3.92
     * (rarer). The Java decoder (when the library is missing) ignores both.
     */
    const val SKIP_CORNER_PENALTY = 60.0
    const val LOG_PRIOR = 640.0

    fun install() {
        GestureTypingDetector.sMirzaSkipCornerPenalty = SKIP_CORNER_PENALTY
        GestureTypingDetector.sMirzaLogPrior = LOG_PRIOR
        GestureTypingDetector.sMirzaShapeFactor = SHAPE_FACTOR
        GestureTypingDetector.sMirzaShapeFree = SHAPE_FREE
        GestureTypingDetector.sMirzaCoverageTolerance = COVERAGE_TOLERANCE
        GestureTypingDetector.sMirzaCoverageFactor = COVERAGE_FACTOR
    }
}
