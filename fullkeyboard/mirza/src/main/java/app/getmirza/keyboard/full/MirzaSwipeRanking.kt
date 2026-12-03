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

    fun install() {
        GestureTypingDetector.sMirzaCoverageTolerance = COVERAGE_TOLERANCE
        GestureTypingDetector.sMirzaCoverageFactor = COVERAGE_FACTOR
    }
}
