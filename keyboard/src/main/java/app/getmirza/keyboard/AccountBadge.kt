package app.getmirza.keyboard

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import app.getmirza.qalam.Icon
import app.getmirza.qalam.IconView
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr

/**
 * The account icon at the top left of the home page (owner, 15 Nov): who is signed in, at a glance.
 * Signed in: the profile photo kept on the phone, else a filled circle with the first letter of the name.
 * Signed out: an empty circle with a person outline.
 * A tap opens [AccountActivity].
 */
object AccountBadge {
    /** First letter to show for [name], or null when there is no usable name. */
    fun initial(name: String): String? =
        name.trim().firstOrNull { it.isLetter() }?.toString()

    fun create(activity: Activity, signedIn: Boolean, name: String, photo: Bitmap?, onClick: () -> Unit): View {
        val size = activity.dp(36)
        val circle = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            if (signedIn) setColor(MirzaTokens.Accent.primary) else {
                setColor(Color.TRANSPARENT)
                setStroke(activity.dp(1), MirzaTokens.textSecondary)
            }
        }
        val letter = if (signedIn) initial(name) else null
        return FrameLayout(activity).apply {
            background = circle
            isClickable = true
            contentDescription = if (signedIn) tr("حساب میرزا: وارد شده‌اید", "Mirza account: signed in") else tr("حساب میرزا: وارد نشده‌اید", "Mirza account: signed out")
            setOnClickListener { onClick() }
            if (signedIn && photo != null) {
                addView(ImageView(activity).apply {
                    setImageBitmap(photo)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    outlineProvider = object : ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: Outline) = outline.setOval(0, 0, view.width, view.height)
                    }
                    clipToOutline = true
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, FrameLayout.LayoutParams(size, size))
            } else if (letter != null) {
                addView(TextView(activity).apply {
                    text = letter
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    textSize = 16f
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, FrameLayout.LayoutParams(size, size))
            } else {
                val icon = IconView(activity, Icon.USER, if (signedIn) Color.WHITE else MirzaTokens.textSecondary)
                val pad = activity.dp(8)
                icon.setPadding(pad, pad, pad, pad)
                // IconView is clickable by default and would swallow the tap before the circle sees it.
                icon.isClickable = false
                addView(icon, FrameLayout.LayoutParams(size, size))
            }
            layoutParams = android.widget.LinearLayout.LayoutParams(size, size).apply { marginStart = activity.dp(8) }
        }
    }
}
