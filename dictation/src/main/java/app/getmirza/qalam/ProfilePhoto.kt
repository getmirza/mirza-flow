package app.getmirza.qalam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * The account's profile photo (owner, 16 Nov: a place for the user's photo in the profile). The photo is stored by
 * Mirza's file service with public read, and its address goes into the account's profile (`profile_data.avatar_url`),
 * the same field the web dashboard shows.
 */
object ProfilePhoto {
    /** Side of the square photo that is uploaded, in pixels; plenty for an avatar, a few dozen KB. */
    const val SIDE = 512

    /**
     * The body of `PATCH /profiles/mine` that sets [avatarUrl] and keeps everything else. The account service replaces
     * the whole `profile_data` on update, so name, saved prompts and other fields are copied from [profile] (the
     * answer of `GET /profiles/mine`); without that, setting a photo would erase them. Only the fields the service
     * accepts are sent.
     */
    fun patchBody(profile: JSONObject, avatarUrl: String): JSONObject {
        val stored = (profile.optJSONObject("data") ?: profile).optJSONObject("profile_data") ?: JSONObject()
        val next = JSONObject()
        for (key in listOf("first_name", "last_name", "meta_data")) {
            if (stored.has(key) && !stored.isNull(key)) next.put(key, stored.get(key))
        }
        next.put("avatar_url", avatarUrl)
        return JSONObject().put("profile_data", next)
    }

    /** The photo address in a `GET /profiles/mine` answer, or null. */
    fun avatarUrl(profile: JSONObject): String? =
        (profile.optJSONObject("data") ?: profile).optJSONObject("profile_data")
            ?.optString("avatar_url")?.takeIf { it.startsWith("https://") }

    /** [bitmap] cropped to its centre square and scaled to [SIDE], as JPEG. */
    fun squareJpeg(bitmap: Bitmap, quality: Int = 85): ByteArray {
        val side = minOf(bitmap.width, bitmap.height)
        val square = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
        val scaled = if (side > SIDE) Bitmap.createScaledBitmap(square, SIDE, SIDE, true) else square
        return ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
    }

    /** Decodes an image no bigger than needed for [SIDE] (a camera photo can be 50 MB as a bitmap). */
    fun decodeSampled(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= SIDE) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        // A camera photo is often stored sideways with a note on how to turn it; apply the note.
        val degrees = runCatching {
            when (android.media.ExifInterface(bytes.inputStream()).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        if (degrees == 0f) return bitmap
        val turn = android.graphics.Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, turn, true)
    }
}
