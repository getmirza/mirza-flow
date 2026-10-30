package app.getmirza.qalam

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.lang.ref.WeakReference

/**
 * Watches which text field has input focus in any app and writes dictated
 * text into it. The user keeps their own keyboard; [FlowBubbleService] shows
 * the mic bubble while an editable field is focused.
 *
 * Nodes are looked up fresh on every event and insertion and never cached,
 * so a stale node from a closed window is never written to.
 */
class FlowAccessibilityService : AccessibilityService() {
    var editableFocused = false
        private set
    /** The app in front as last seen; the bubble reads it when it starts so it need not wait for the next switch. */
    var frontApp: String? = null
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        current = WeakReference(this)
        FlowBubbleService.sync(this)
        updateFocus()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // The config subscribes only to focus and window changes.
        if (event != null) updateFocus()
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        detach()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        detach()
        super.onDestroy()
    }

    private fun detach() {
        if (current.get() === this) current = WeakReference(null)
        editableFocused = false
        FlowBubbleService.sync(this)
    }

    /** The app whose window is in front now (not the keyboard or system bars), or null when unknown. */
    private fun frontPackage(): String? = runCatching {
        windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }
            ?.root?.packageName?.toString()
    }.getOrNull()

    private fun updateFocus() {
        val front = frontPackage()
        if (front != null && front != frontApp) {
            frontApp = front
            appListener?.invoke(front)
        }
        val focused = focusedEditable() != null
        if (focused == editableFocused) return
        editableFocused = focused
        focusListener?.invoke(focused)
    }

    private fun focusedEditable(): AccessibilityNodeInfo? =
        runCatching { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()?.takeIf { it.isEditable }

    /**
     * Inserts [text] at the cursor of the focused field.
     * Tries ACTION_SET_TEXT first, then clipboard + ACTION_PASTE for apps that
     * do not support it. Returns false when nothing could be inserted.
     */
    fun insertText(text: String): Boolean {
        val node = focusedEditable() ?: return false
        // Password fields expose masked text; splicing it would corrupt the value.
        val hint = node.hintText?.toString()
        val rawNodeText = node.text?.toString().orEmpty()
        val existing = when {
            node.isPassword -> null
            node.isShowingHintText -> ""
            hint != null && rawNodeText == hint -> ""
            rawNodeText.equals("Message", ignoreCase = true) -> ""
            rawNodeText.equals("پیام", ignoreCase = true) -> ""
            else -> rawNodeText
        }
        val splice = existing?.let { spliceDictation(it, node.textSelectionStart, node.textSelectionEnd, text) }

        if (splice != null && node.supports(AccessibilityNodeInfo.ACTION_SET_TEXT)) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, splice.text)
            }
            if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                node.performAction(
                    AccessibilityNodeInfo.ACTION_SET_SELECTION,
                    Bundle().apply {
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, splice.cursor)
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, splice.cursor)
                    },
                )
                return true
            }
        }

        // Paste fallback. The text stays on the clipboard so the user can paste
        // it by hand if the app also rejects ACTION_PASTE.
        copyToClipboard(this, splice?.inserted?.ifEmpty { null } ?: text)
        return node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }

    private fun AccessibilityNodeInfo.supports(action: Int) = actionList.any { it.id == action }

    companion object {
        private var current = WeakReference<FlowAccessibilityService>(null)

        /** Running instance in this process, or null when the service is off. */
        val instance: FlowAccessibilityService? get() = current.get()

        /** Called on the main thread when another app comes to the front; gets its package name. */
        var appListener: ((String) -> Unit)? = null

        /** Called on the main thread when an editable field gains or loses focus. */
        var focusListener: ((Boolean) -> Unit)? = null

        /** True when the user enabled the service in system settings (it may still be starting). */
        fun isEnabled(context: Context): Boolean {
            val me = ComponentName(context, FlowAccessibilityService::class.java)
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ).orEmpty()
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }

        fun copyToClipboard(context: Context, text: String) {
            val clipboard = context.getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Mirza Qalam", text))
        }
    }
}
