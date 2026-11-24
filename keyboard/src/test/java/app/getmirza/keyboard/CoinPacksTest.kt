package app.getmirza.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoinPacksTest {
    @Test fun `the three coin packs use the shop's store ids`() {
        assertEquals(listOf("coins_100", "coins_300", "coins_1200"), CoinPacks.all.map { it.sku })
        assertEquals(1200, CoinPacks.bySku("coins_1200")?.coins)
    }

    @Test fun `an unknown coin id is not a pack`() {
        assertNull(CoinPacks.bySku("coins_999"))
    }

    @Test fun `the 1200 pack says its bonus coins and the store price shows as given`() {
        val label = CoinPacks.label(CoinPacks.bySku("coins_1200")!!, storePrice = "۲۴۰٬۰۰۰ تومان")
        assertTrue(label.contains("۲۰۰"))
        assertTrue(label.contains("۲۴۰٬۰۰۰ تومان"))
    }

    @Test fun `without a store price the label has no price text`() {
        val label = CoinPacks.label(CoinPacks.bySku("coins_100")!!, storePrice = null)
        assertFalse(label.contains("تومان"))
    }

    @Test fun `restore keeps coin packs and drops unknown products`() {
        val kept = myketRestorableSkus(listOf("coins_300", "dictation_1h_monthly", "other_app_item"))
        assertEquals(listOf("coins_300", "dictation_1h_monthly"), kept)
    }
}
