package app.getmirza.keyboard

import app.getmirza.qalam.ApiException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class MyketPurchaseDecisionTest {
    @Test fun `a confirmed purchase is consumed including a replay`() {
        assertEquals(MyketPurchaseDecision.Consume, myketPurchaseDecision(httpCode = 200))
        assertEquals(MyketPurchaseDecision.Consume, myketPurchaseDecision(httpCode = 200))
    }

    @Test fun `a purchase taken by another account stays owned and explains the account`() {
        val decision = keep(ApiException(409, "purchase_taken"))
        assertTrue(decision.message.contains("حساب میرزای دیگری"))
    }

    @Test fun `an unconfirmed purchase stays owned and explains that Myket did not confirm it`() {
        val decision = keep(ApiException(402, "purchase_not_valid"))
        assertTrue(decision.message.contains("مایکت این خرید را تأیید نکرد"))
    }

    @Test fun `an unknown product stays owned and names the unavailable package`() {
        val decision = keep(ApiException(400, "unknown_product"))
        assertTrue(decision.message.contains("بسته‌ی این خرید"))
    }

    @Test fun `temporary and network failures stay owned for a later retry`() {
        val retry = keep(ApiException(503, "myket_unavailable")).message
        assertEquals(retry, keep(IOException("timeout")).message)
        assertEquals(retry, keep(ApiException(500, "server_error")).message)
        assertEquals(retry, keep(ApiException(429, "rate_limited")).message)
        assertTrue(myketPurchaseDecision(httpCode = 500) is MyketPurchaseDecision.Keep)
    }

    @Test fun `authentication failures stay owned and ask for sign in`() {
        val unauthorized = keep(ApiException(401, "unauthorized"))
        val forbidden = keep(ApiException(403, "forbidden"))
        assertEquals(unauthorized.message, forbidden.message)
        assertTrue(unauthorized.message.contains("دوباره وارد حساب میرزا شوید"))
    }

    @Test fun `restore keeps only known dictation packs`() {
        val restored = myketRestorableSkus(listOf("other_product", "dictation_5h_monthly"))
        assertEquals(listOf("dictation_5h_monthly"), restored)
        assertFalse(restored.contains("other_product"))
        assertNotEquals(SubscriptionPlans.all.size + 1, restored.size)
    }

    private fun keep(error: Throwable): MyketPurchaseDecision.Keep {
        val decision = myketPurchaseDecision(failure = error)
        assertTrue(decision is MyketPurchaseDecision.Keep)
        return decision as MyketPurchaseDecision.Keep
    }
}
