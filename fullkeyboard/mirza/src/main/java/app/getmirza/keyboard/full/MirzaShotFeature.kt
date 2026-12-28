package app.getmirza.keyboard.full

import android.inputmethodservice.InputMethodService
import android.view.View
import android.widget.FrameLayout
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.Snack
import app.getmirza.qalam.tr

/**
 * Screenshots in the keyboard (spec ک۵–ک۷, B4), kept out of [MirzaFullKeyboardService] except a few hook lines: the
 * chip beside the copied-text chip in the top bar, the crop page in the keys' frame, and sending.
 * [frame]: the keys' frame for a page (height, bottom inset), null while it has no size.
 */
class MirzaShotFeature(
    private val ims: InputMethodService,
    val shots: MirzaShots,
    private val closePages: () -> Unit,
    private val frame: () -> Pair<Int, Int>?,
    private val showClip: (Boolean) -> Unit,
    /** The keyboard's input session: it changes when another field opens or the keyboard closes. */
    private val session: () -> Int,
) {
    private var textChip: View? = null
    private var textChipShown: () -> Boolean = { false }
    private var shotChip: MirzaShotChipView? = null
    var cropPanel: MirzaCropPanel? = null
        private set

    /** The top bar's chip row: the copied-text chip, and the screenshot chip when no text chip shows. */
    fun chipRow(palette: TopBarPalette, text: View, textShown: () -> Boolean): View {
        textChip = text
        textChipShown = textShown
        val chip = MirzaShotChipView(ims, palette, onAction = { action -> shots.chip.shown?.let { onAction(action, it) } }, onClose = { shots.dismissChip() })
        shotChip = chip
        shots.onChipChanged = { syncChips() }
        return FrameLayout(ims).apply {
            addView(text, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(chip.view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }.also { syncChips() }
    }

    /** The copied-text chip wins; the screenshot chip shows only when there is none. */
    fun syncChips() {
        val text = textChipShown()
        val shot = !text && shots.chip.shown != null
        textChip?.visibility = if (text) View.VISIBLE else View.GONE
        shotChip?.view?.visibility = if (shot) View.VISIBLE else View.GONE
        if (shot) shots.chip.shown?.let { shotChip?.show(it, shots) }
        showClip(text || shot)
    }

    fun createCropPanel(palette: TopBarPalette): MirzaCropPanel =
        MirzaCropPanel(ims, palette, onSend = ::send, onBack = { closePages() }).also { cropPanel = it }

    fun closeCrop() { cropPanel?.takeIf { it.isShowing }?.hide() }

    fun onAction(action: ShotAction, shot: Shot?) {
        when (action) {
            ShotAction.ALLOW -> runCatching { ims.startActivity(MirzaImageAccessActivity.intent(ims)) }
            ShotAction.NOT_NOW -> Unit // the page remembers it
            ShotAction.SEND -> shot?.let { send(it, CropBox.FULL) }
            ShotAction.CROP -> shot?.let(::openCrop)
            ShotAction.PIN -> Unit // the clipboard page keeps it
        }
    }

    private fun openCrop(shot: Shot) {
        val panel = cropPanel ?: return
        val (height, inset) = frame() ?: return
        shots.dismissChip()
        closePages()
        val asked = session()
        shots.thumbnail(shot, CROP_PREVIEW_PX) { picture ->
            // Another field, a password field or private mode meanwhile: the picture never shows there.
            if (session() != asked || shots.isBlocked) return@thumbnail picture?.recycle() ?: Unit
            if (picture == null) return@thumbnail say(tr("عکس صفحه باز نشد.", "The screenshot didn't open."))
            // The keyboard window's own height (landscape, split screen), else the screen's (review TOPROW 1, F5).
            val room = ims.window?.window?.decorView?.height?.takeIf { it > 0 } ?: ims.resources.displayMetrics.heightPixels
            panel.show(shot, picture, cropHeight(height, room), inset)
        }
    }

    /** Private mode on: the crop page closes; the clipboard page draws again without the screenshot. */
    fun onPrivateMode(on: Boolean) {
        shots.onPrivateMode(on)
        if (on) closeCrop()
    }

    /** Crops on a worker, then commits into the field that was open at the tap, or opens the share sheet. */
    fun send(shot: Shot, box: CropBox) {
        val asked = session()
        android.util.Log.i(TAG, "send asked, cropped=${!box.isFull}")
        shots.dismissChip()
        closePages()
        shots.prepare(shot, box) { uri ->
            if (uri == null) return@prepare say(tr("عکس صفحه فرستاده نشد.", "The screenshot wasn't sent."))
            // Another field (or chat) opened meanwhile: never commit into it; the share sheet lets the person choose.
            // The keyboard closed: nothing opens over what the person does now.
            val same = session() == asked
            if (!same && !shots.isOpen) {
                android.util.Log.i(TAG, "send: dropped, keyboard closed")
                return@prepare Monitoring.event(EVENT, mapOf("action" to "dropped", "cropped" to !box.isFull))
            }
            val info = if (same) ims.currentInputEditorInfo else null
            val result = MirzaImageSend.send(ims, info, info?.let { ims.currentInputConnection }, uri)
            if (result == MirzaImageSend.Result.FAILED) say(tr("عکس صفحه فرستاده نشد.", "The screenshot wasn't sent."))
            android.util.Log.i(TAG, "send: ${result.name.lowercase()}, cropped=${!box.isFull}")
            Monitoring.event(EVENT, mapOf("action" to result.name.lowercase(), "cropped" to !box.isFull))
        }
    }

    /**
     * Sends a copied file (owner, 19 Dec 2026) as a picture is sent: into the field that was open at the tap when it
     * takes the file's type, else the share sheet. The event carries no name and no type.
     */
    fun sendFile(item: ClipItem) {
        val asked = session()
        closePages()
        shots.prepareFile(item.uri.orEmpty(), item.text) { uri ->
            if (uri == null) return@prepareFile say(tr("فایل فرستاده نشد.", "The file wasn't sent."))
            val same = session() == asked
            if (!same && !shots.isOpen) return@prepareFile Monitoring.event(EVENT, mapOf("action" to "dropped", "file" to true))
            val info = if (same) ims.currentInputEditorInfo else null
            val result = MirzaImageSend.send(
                ims, info, info?.let { ims.currentInputConnection }, uri,
                mime = item.mime ?: "application/octet-stream", label = item.text, title = tr("فرستادن فایل", "Send file"),
            )
            if (result == MirzaImageSend.Result.FAILED) say(tr("فایل فرستاده نشد.", "The file wasn't sent."))
            Monitoring.event(EVENT, mapOf("action" to result.name.lowercase(), "file" to true))
        }
    }

    private fun say(text: String) = Snack.show(ims.applicationContext, text)

    companion object {
        /**
         * The crop page's height (owner, 28 Nov: "crop must be full screen; it is too small to edit"): most of the room
         * the keyboard's window has ([screen]) while it is open, never less than the keys' frame [frame]. The keyboard
         * is its usual height again after it.
         */
        fun cropHeight(frame: Int, screen: Int): Int = maxOf(frame, (screen * CROP_SCREEN_SHARE).toInt())
        private const val CROP_SCREEN_SHARE = 0.85f

        const val EVENT = "keyboard_image"
        private const val TAG = "MirzaShots"
        private const val CROP_PREVIEW_PX = 1080
    }
}
