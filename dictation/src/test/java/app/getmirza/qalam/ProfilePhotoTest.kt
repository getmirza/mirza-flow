package app.getmirza.qalam

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ProfilePhotoTest {
    // The account service replaces the whole profile_data on update: setting a photo must carry the rest along.
    @Test fun `setting the photo keeps name and saved prompts`() {
        val profile = JSONObject("""{"uid":"p1","profile_data":{"first_name":"مهدی","last_name":"ک","avatar_url":"https://old/a.jpg",
            "meta_data":{"personal_prompts":[{"name":"x"}]}}}""")
        val pd = ProfilePhoto.patchBody(profile, "https://getmirza.ir/api/media/v1/f/u1/avatar.jpg").getJSONObject("profile_data")
        assertEquals("مهدی", pd.getString("first_name"))
        assertEquals("ک", pd.getString("last_name"))
        assertEquals("x", pd.getJSONObject("meta_data").getJSONArray("personal_prompts").getJSONObject(0).getString("name"))
        assertEquals("https://getmirza.ir/api/media/v1/f/u1/avatar.jpg", pd.getString("avatar_url"))
    }

    @Test fun `only the fields the service accepts are sent, also from a wrapped answer`() {
        val profile = JSONObject("""{"data":{"profile_data":{"first_name":"a","legacy_ice_key":1,"last_name":null}}}""")
        val pd = ProfilePhoto.patchBody(profile, "https://x/y.jpg").getJSONObject("profile_data")
        assertEquals(setOf("first_name", "avatar_url"), pd.keys().asSequence().toSet())
        assertFalse(pd.has("legacy_ice_key"))
    }

    @Test fun `only an https photo address is used`() {
        assertEquals("https://x/a.jpg", ProfilePhoto.avatarUrl(JSONObject("""{"profile_data":{"avatar_url":"https://x/a.jpg"}}""")))
        assertNull(ProfilePhoto.avatarUrl(JSONObject("""{"profile_data":{"avatar_url":"javascript:alert(1)"}}""")))
        assertNull(ProfilePhoto.avatarUrl(JSONObject("""{"profile_data":{}}""")))
    }
}
