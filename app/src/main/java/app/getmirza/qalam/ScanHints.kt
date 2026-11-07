package app.getmirza.qalam

import kotlin.math.abs

/** The short guide line over the camera picture (plan §5.12). Pure, so it is unit-tested. */
object ScanHints {
    val FIND: String get() = tr("کاغذ را کامل در تصویر بگیرید", "Get the whole page in the picture")
    val DARK: String get() = tr("نور کم است؛ چراغ را روشن کنید", "Too dark; turn on the flash")
    val CLOSER: String get() = tr("کمی نزدیک‌تر بیایید", "Move a little closer")
    val FARTHER: String get() = tr("کمی عقب‌تر بروید", "Move back a little")
    val FOUND: String get() = tr("کاغذ پیدا شد", "Page found")

    /** Mean brightness (0..255) below this counts as too dark to read a page well. */
    const val DARK_LEVEL = 50

    /** A page smaller than this share of the picture is too far away. */
    const val MIN_AREA = 0.15f

    /** A corner this close to the picture's edge (share of its size) means part of the page may be cut off. */
    const val EDGE = 0.02f

    /**
     * [corners] in the picture's pixels ([width] x [height]), or null when no page is seen;
     * [brightness] is the picture's mean brightness; [torchOn] whether the phone's light is on.
     */
    fun hint(corners: List<PagePoint>?, width: Int, height: Int, brightness: Int, torchOn: Boolean): String {
        if (corners == null) return if (brightness < DARK_LEVEL && !torchOn) DARK else FIND
        val nearEdge = corners.any { it.x < EDGE * width || it.y < EDGE * height || it.x > (1 - EDGE) * width || it.y > (1 - EDGE) * height }
        if (nearEdge) return FARTHER
        if (area(corners) < MIN_AREA * width * height) return CLOSER
        return FOUND
    }

    /** Area of the four-cornered shape (shoelace formula). */
    fun area(corners: List<PagePoint>): Float {
        var twice = 0f
        for (i in corners.indices) {
            val a = corners[i]
            val b = corners[(i + 1) % corners.size]
            twice += a.x * b.y - b.x * a.y
        }
        return abs(twice) / 2
    }
}
