package app.getmirza.qalam

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * The first page of a fresh install, until the new onboarding (three pictures, then this) comes in step 4:
 * the Mirza mark, one sentence about the app, signing in, and "فعلاً بدون ورود" — the recorder works without
 * an account. Permissions are not asked here; each is asked where it is first needed.
 */
class SignInScreen(private val context: Context, private val onSignIn: (provider: String?) -> Unit, private val onSkip: () -> Unit) {
    val view: View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setBackgroundColor(MirzaTokens.background)
        isClickable = true // nothing behind it can be tapped
        val pad = context.dp(24)
        setPadding(pad, pad, pad, pad)

        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(ImageView(context).apply { setImageResource(R.drawable.mirza_mark); contentDescription = "میرزا" },
                LinearLayout.LayoutParams(context.dp(96), context.dp(96)))
            addView(context.text("میرزا قلم", MirzaTokens.Type.h4).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(24) })
            addView(context.text("جلسه را ضبط کنید؛ متن و خلاصه خودشان می‌آیند.\nدر هر برنامه‌ای حرف بزنید؛ میرزا می‌نویسد.", MirzaTokens.Type.body1, MirzaTokens.textSecondary).apply {
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
        }, LinearLayout.LayoutParams(MATCH, 0, 1f))

        addView(context.primaryButton("ورود به حساب میرزا") { onSignIn(null) }, LinearLayout.LayoutParams(MATCH, WRAP))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(context.secondaryButton("با گوگل") { onSignIn("google") }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = context.dp(8) })
            addView(context.secondaryButton("با تلگرام") { onSignIn("telegram") }, LinearLayout.LayoutParams(0, WRAP, 1f))
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
        addView(context.textButton("فعلاً بدون ورود") { onSkip() }.apply { setTextColor(MirzaTokens.textSecondary) },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
        addView(context.text("ضبط‌ها همیشه روی گوشی شما می‌مانند. متن و خلاصه در حساب میرزای شما نگه داشته می‌شوند.", MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
    }
}
