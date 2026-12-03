package app.getmirza.keyboard

import app.getmirza.qalam.ApiException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.io.IOException

class SubscriptionPlansTest {
    @Test fun `the three packages match the owner's prices and hours`() {
        assertEquals(listOf(1, 5, 10), SubscriptionPlans.all.map { it.hours })
        assertEquals(listOf(99_000, 199_000, 349_000), SubscriptionPlans.all.map { it.priceToman })
        assertNull(SubscriptionPlans.bySku("coins_ten"))
    }

    @Test fun `the app sells exactly the SKUs the shop grants`() {
        // The shop's catalog is the other half of this contract; a SKU only one side knows would take money for nothing.
        val catalog = File("../../shop/app/apps/bazaar/catalog.py").takeIf { it.isFile } ?: return
        val shopSkus = Regex("""Plan\("([a-z0-9_]+)", (\d+)""").findAll(catalog.readText()).map { it.groupValues[1] to it.groupValues[2].toInt() }.toList()
        assertEquals(shopSkus, SubscriptionPlans.all.map { it.sku to it.hours * 3600 })
    }

    @Test fun `a purchase that is paid but not yet added says so, other cases say what to do`() {
        val taken = SubscriptionPlans.verifyError(ApiException(409, ""))
        val unknown = SubscriptionPlans.verifyError(ApiException(402, ""))
        val later = SubscriptionPlans.verifyError(ApiException(503, ""))
        assertEquals(later, SubscriptionPlans.verifyError(IOException("timeout")))
        assertNotEquals(taken, later)
        assertNotEquals(unknown, later)
    }

    @Test fun `when the site payment page does not open, a lost sign-in says sign in, anything else says try again`() {
        val signIn = SubscriptionPlans.siteBuyError(ApiException(401, ""))
        assertEquals(signIn, SubscriptionPlans.siteBuyError(ApiException(403, "")))
        val later = SubscriptionPlans.siteBuyError(ApiException(503, ""))
        assertEquals(later, SubscriptionPlans.siteBuyError(IOException("timeout")))
        assertNotEquals(signIn, later)
    }

    // Owner, 3 Dec: "we moved away from time-limited packs"; like ChatGPT, no exact amounts. A name, a benefit, a price.
    @Test fun `each plan reads as a name, a one-line benefit and a price - no hours`() {
        assertEquals(listOf("پایه", "استاندارد", "حرفه‌ای"), SubscriptionPlans.all.map { it.name() })
        assertEquals(listOf("برای پیام‌های کوتاه هر روز", "برای کسی که هر روز زیاد می‌نویسد", "برای کار و نوشتن طولانی"), SubscriptionPlans.all.map { it.benefit() })
        assertEquals("استاندارد، ۱۹۹ هزار تومان در ماه", SubscriptionPlans.all[1].label())
        SubscriptionPlans.all.forEach { assertFalse(it.label(), it.label().contains("ساعت")) }
        assertEquals("استفاده‌ی منصفانه", SubscriptionPlans.FAIR_USE)
    }
}
