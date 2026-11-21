package app.getmirza.qalam

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import java.io.File
import java.util.concurrent.ExecutorService

/**
 * The profile photo in the account card: a round photo and «افزودن عکس» / «تغییر عکس». Picking uses Android's
 * own photo picker (no storage permission). The photo is kept on the phone too, so the card shows it at once and
 * offline. The activity forwards [onActivityResult].
 */
class ProfilePhotoRow(private val activity: Activity, private val api: MirzaApi, private val io: ExecutorService) {
    private val photo = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(MirzaTokens.grey200) }
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setOval(0, 0, view.width, view.height)
        }
        clipToOutline = true
        contentDescription = tr("عکس پروفایل", "Profile photo")
        setOnClickListener { pick() }
    }
    private val button = activity.textButton("") { pick() }
    private var busy = false

    val view: View = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(photo, LinearLayout.LayoutParams(activity.dp(SIZE_DP), activity.dp(SIZE_DP)))
        addView(button, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = activity.dp(12) })
    }

    private val cache get() = cacheFile(activity)
    private val prefs get() = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Shows the kept photo, then asks the account for its current one (it may have changed on the website). */
    fun refresh() {
        show()
        io.execute {
            val answer = runCatching { api.fetchProfilePhoto() }
            if (answer.isFailure) return@execute
            val url = answer.getOrNull()
            if (url == null) {
                // The account has no photo (or another account signed in): nothing old stays on screen.
                if (cache.exists()) { cache.delete(); prefs.edit().remove(KEY_URL).remove(KEY_USER).apply() }
                activity.runOnUiThread { if (!activity.isFinishing) show() }
                return@execute
            }
            if (url == prefs.getString(KEY_URL, null) && cache.isFile && ownPhoto()) return@execute
            val bytes = api.fetchImage(url) ?: return@execute
            if (runCatching { cache.writeBytes(bytes) }.isFailure) return@execute
            prefs.edit().putString(KEY_URL, url).putString(KEY_USER, Prefs(activity).userId).apply()
            activity.runOnUiThread { if (!activity.isFinishing) show() }
        }
    }

    private fun show() {
        val bitmap = kept(activity)
        if (bitmap != null) photo.setImageBitmap(bitmap) else photo.setImageDrawable(null)
        if (!busy) button.text = if (bitmap != null) tr("تغییر عکس", "Change photo") else tr("افزودن عکس", "Add photo")
    }

    private fun ownPhoto() = ownPhoto(activity)

    private fun pick() {
        if (busy) return
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Intent(MediaStore.ACTION_PICK_IMAGES)
        else Intent(Intent.ACTION_GET_CONTENT).setType("image/*")
        runCatching { activity.startActivityForResult(intent, REQUEST) }
            .onFailure { Snack.show(activity, tr("انتخاب عکس روی این گوشی باز نشد.", "Couldn't open the photo picker on this phone.")) }
    }

    /** Returns true when it was this row's result. */
    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQUEST) return false
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null) return true
        busy = true
        button.text = tr("در حال بارگذاری عکس…", "Uploading the photo…")
        Monitoring.event("profile_photo_start")
        io.execute {
            val result = runCatching {
                val raw = activity.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("no image")
                val bitmap = ProfilePhoto.decodeSampled(raw) ?: error("not an image")
                val jpeg = ProfilePhoto.squareJpeg(bitmap)
                val url = api.setProfilePhoto(jpeg)
                cache.writeBytes(jpeg)
                prefs.edit().putString(KEY_URL, url).putString(KEY_USER, Prefs(activity).userId).apply()
            }
            result.exceptionOrNull()?.let { Report.problem("profile_photo_failed", it.message ?: it::class.java.simpleName, it) }
            if (result.isSuccess) Monitoring.event("profile_photo_saved")
            activity.runOnUiThread {
                busy = false
                if (activity.isFinishing) return@runOnUiThread
                show()
                Snack.show(activity, result.exceptionOrNull()?.let { UserErrors.text(it, tr("عکس ذخیره نشد", "The photo wasn't saved")) } ?: tr("عکس پروفایل ذخیره شد", "Profile photo saved"))
            }
        }
        return true
    }

    companion object {
        /**
         * The photo kept on the phone for the signed-in account, or null. The home page's account icon shows it too
         * (owner, 21 Nov: the icon kept the letter after a new photo was saved).
         */
        fun kept(context: Context): android.graphics.Bitmap? =
            cacheFile(context).takeIf { it.isFile && ownPhoto(context) }?.let { BitmapFactory.decodeFile(it.path) }

        private fun cacheFile(context: Context) = File(context.filesDir, "profile-photo.jpg")

        /** The kept photo is the signed-in account's (after a sign-out another account must not see it). */
        private fun ownPhoto(context: Context) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_USER, null) == Prefs(context).userId

        private const val SIZE_DP = 56
        private const val REQUEST = 7301
        private const val PREFS = "mirza_profile_photo"
        private const val KEY_URL = "url"
        private const val KEY_USER = "user"
    }
}
