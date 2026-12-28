package app.getmirza.keyboard.full

import app.getmirza.keyboard.full.MirzaPreviousKeyboard.Origin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** «قبلاً با کدام کیبورد تایپ می‌کردید؟» (owner, 15 Dec 2026): the keyboard the phone used before comes first. */
class MirzaPreviousKeyboardTest {
    @Test fun `the phone's keyboard before Mirza is known from its id`() {
        assertEquals(Origin.SAMSUNG, MirzaPreviousKeyboard.originOf("com.samsung.android.honeyboard/.service.HoneyBoardService"))
        assertEquals(Origin.GBOARD, MirzaPreviousKeyboard.originOf("com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME"))
        assertEquals(Origin.SWIFTKEY, MirzaPreviousKeyboard.originOf("com.touchtype.swiftkey/com.touchtype.KeyboardService"))
        assertNull(MirzaPreviousKeyboard.originOf("com.example.kb/.Ime"))
        assertNull(MirzaPreviousKeyboard.originOf(null))
    }

    @Test fun `the keyboard before is first, then the others on the phone, then the iPhone, other last`() {
        assertEquals(
            listOf(Origin.GBOARD, Origin.SAMSUNG, Origin.IPHONE, Origin.SWIFTKEY, Origin.OTHER),
            MirzaPreviousKeyboard.order(Origin.GBOARD, setOf(Origin.SAMSUNG, Origin.GBOARD), samsungPhone = true),
        )
        assertEquals(
            listOf(Origin.SWIFTKEY, Origin.GBOARD, Origin.IPHONE, Origin.OTHER),
            MirzaPreviousKeyboard.order(Origin.SWIFTKEY, setOf(Origin.GBOARD, Origin.SWIFTKEY), samsungPhone = false),
        )
    }

    @Test fun `with the keyboard before unknown, the phone's own keyboard is first`() {
        assertEquals(Origin.SAMSUNG, MirzaPreviousKeyboard.order(null, emptySet(), samsungPhone = true).first())
        assertEquals(Origin.GBOARD, MirzaPreviousKeyboard.order(null, emptySet(), samsungPhone = false).first())
    }

    @Test fun `samsung's keyboard is offered only on a samsung phone or when it is on the phone`() {
        assertEquals(false, Origin.SAMSUNG in MirzaPreviousKeyboard.order(Origin.GBOARD, setOf(Origin.GBOARD), samsungPhone = false))
    }

    @Test fun `the iPhone lays the keys out as the iPhone does`() {
        assertEquals(MirzaKeyboardProfile.Template.APPLE, Origin.IPHONE.template)
        assertNull("another keyboard leaves the keys as they are", Origin.OTHER.template)
    }
}
