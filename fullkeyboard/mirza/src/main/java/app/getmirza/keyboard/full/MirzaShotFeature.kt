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
        showClip(text || shot)
    }

    fun createCropPanel(palette: TopBarPalette): MirzaCropPanel =
        MirzaCropPanel(ims, palette, onSend = ::send, onBack = { closePages() }).also { cropPanel = it }

    fun closeCrop() { cropPanel?.takeIf { it.isShowing }?.hide() }

    fun onAction(action: ShotAction, shot: Shot?) {
        when (action) {
            ShotAction.ALLOW -> runCatching { ims.startActivity(MirzaImageAccessActivity.intent(ims)) }
            ShotAction.NOT_NOW -> MirzaImageAccess.setDeclined(ims, true)
            ShotAction.SEND -> shot?.let { send(it, CropBox.FULL) }
            ShotAction.CROP -> shot?.let(::openCrop)
        }
    }

    private fun openCrop(shot: Shot) {
        val panel = cropPanel ?: return
        val (height, inset) = frame() ?: return
        shots.dismissChip()
        closePages()
        shots.thumbnail(shot, CROP_PREVIEW_PX) { picture ->
            if (picture == null) return@thumbnail say(tr("عکس صفحه باز نشد.", "The screenshot didn't open."))
            panel.show(shot, picture, height, inset)
        }
    }

    /** Crops on a worker, then commits into the field that was open at the tap, or opens the share sheet. */
    fun send(shot: Shot, box: CropBox) {
        val asked = ims.currentInputEditorInfo?.let { it.packageName to it.fieldId }
        android.util.Log.i(TAG, "send asked, cropped=${!box.isFull}")
        shots.dismissChip()
        closePages()
        shots.prepare(shot, box) { uri ->
            if (uri == null) return@prepare say(tr("عکس صفحه فرستاده نشد.", "The screenshot wasn't sent."))
            val info = ims.currentInputEditorInfo?.takeIf { asked != null && it.packageName to it.fieldId == asked }
            // Another field opened meanwhile: never commit into it; the share sheet lets the person choose.
            val result = MirzaImageSend.send(ims, info, info?.let { ims.currentInputConnection }, uri)
            if (result == MirzaImageSend.Result.FAILED) say(tr("عکس صفحه فرستاده نشد.", "The screenshot wasn't sent."))
            android.util.Log.i(TAG, "send: ${result.name.lowercase()}, cropped=${!box.isFull}")
            Monitoring.event(EVENT, mapOf("action" to result.name.lowercase(), "cropped" to !box.isFull))
        }
    }

    private fun say(text: String) = Snack.show(ims.applicationContext, text)

    companion object {
        const val EVENT = "keyboard_image"
        private const val TAG = "MirzaShots"
        private const val CROP_PREVIEW_PX = 1080
    }
}
