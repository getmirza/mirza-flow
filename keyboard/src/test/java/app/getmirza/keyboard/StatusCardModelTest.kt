package app.getmirza.keyboard

import app.getmirza.qalam.DictationSubscription
import app.getmirza.qalam.ServerCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Owner, 3 Dec: one subscription card at the top of the main screen (replaces the 1 Dec «اشتراک‌ها» row with the status
 * as its caption). It always shows: the plan or the gift, the time left with a bar where the size is known, the end
 * date, and one action — «خرید» or «تمدید» when low or ended, otherwise «جزئیات». Signed out it invites to sign in;
 * while the status is read it shows the last known one, never an empty card; a failed read says so with «دوباره».
 */
class StatusCardModelTest {
    private val now = 1_800_000_000_000L // 2027-01-15
    private val far = "2027-02-15T10:00:00"
    private val soon = "2027-01-15T20:00:00"

    private fun sub(seconds: Long, until: String? = far, trial: Boolean = false, active: Boolean = true) =
        DictationSubscription(active, secondsLeft = seconds, expiresAt = until, activeSessions = 0, maxSessions = 2, trial = trial)

    private fun face(
        sub: DictationSubscription?,
        read: Boolean = true,
        refreshing: Boolean = false,
        signedIn: Boolean = true,
        sessionEnded: Boolean = false,
        ended: String = "",
    ) = StatusCardModel.face(signedIn, sessionEnded, sub, read, refreshing, ended, now)

    // Owner, 16 Dec 2026 (replaces 3 Dec «no amount»): «بفهمم چقدر از اعتبارم مونده و چقدر زمان دارم».
    @Test fun `active plan shows the time left, the end date with days left and «جزئیات»`() {
        val f = face(sub(5 * 3600 + 20 * 60, until = "2027-01-25T08:00:00Z"))
        assertEquals(StatusKind.ACTIVE, f.kind)
        assertTrue(f.title, f.title.contains("دیکته‌ی آنلاین"))
        assertEquals("۵ ساعت و ۲۰ دقیقه مانده", f.amount)
        assertTrue(f.until!!, f.until!!.endsWith("۱۰ روز مانده"))
        assertNull("a plan's size is not known: no bar", f.progress)
        assertEquals(StatusAction.DETAILS, f.action)
        assertFalse(f.warn)
    }

    @Test fun `days left count a started day as one and the last day says so`() {
        assertEquals(1L, StatusCardModel.daysLeft("2027-01-15T09:00:00Z", now))
        assertEquals(2L, StatusCardModel.daysLeft("2027-01-16T09:00:00Z", now))
        assertNull(StatusCardModel.daysLeft("not a date", now))
        val f = face(sub(3 * 3600, until = "2027-01-15T20:00:00Z"))
        assertTrue(f.until!!, f.until!!.contains("آخرین روز"))
    }

    // Owner, 15 Dec 2026: «این لوگوی هشدار را فقط ۳ روز آخر بسته نشان بده» — a plan warns by its end date only.
    @Test fun `a plan warns in its last three days and in its last ten minutes`() {
        assertEquals(StatusKind.LOW, face(sub(5 * 60)).kind)
        assertEquals(StatusKind.ACTIVE, face(sub(11 * 60)).kind)
        assertEquals(StatusKind.ACTIVE, face(sub(5 * 3600, until = "2027-01-18T20:00:00")).kind)
        assertEquals(StatusKind.LOW, face(sub(5 * 3600, until = "2027-01-17T20:00:00")).kind)
    }

    @Test fun `little time left warns in words and offers «تمدید» for a plan, «خرید» for the gift`() {
        val f = face(sub(5 * 3600, until = soon))
        assertEquals(StatusKind.LOW, f.kind)
        assertTrue(f.warn)
        assertTrue("the warning is in words, not colour alone: ${f.title}", f.title.contains("تمام"))
        assertEquals(StatusAction.RENEW, f.action)
        assertEquals("تمدید", StatusCardModel.label(f.action))
        val gift = face(sub(5 * 60, trial = true))
        assertTrue(gift.title, gift.title.contains("هدیه") && gift.title.contains("تمام"))
        assertEquals("a gift cannot be renewed", StatusAction.BUY, gift.action)
        val ending = face(sub(5 * 3600, until = soon))
        assertEquals("ends within a day: low too", StatusKind.LOW, ending.kind)
    }

    // Review, 3 Dec: a plan whose end date has passed is not live, whatever the last known seconds say.
    @Test fun `a plan whose end date has passed is not shown as live`() {
        val past = face(sub(5 * 3600, until = "2027-01-10T10:00:00"), read = false)
        assertTrue("not active: ${past.kind}", past.kind != StatusKind.ACTIVE && past.kind != StatusKind.LOW)
    }

    @Test fun `an ended plan offers «تمدید», an ended gift «خرید»`() {
        val f = face(null, ended = "plan")
        assertEquals(StatusKind.ENDED, f.kind)
        assertTrue(f.title, f.title.contains("تمام"))
        assertEquals(StatusAction.RENEW, f.action)
        assertTrue(f.warn)
        val gift = face(sub(0, active = false), ended = "gift")
        assertEquals(StatusKind.ENDED, gift.kind)
        assertEquals(StatusAction.BUY, gift.action)
        assertEquals("خرید", StatusCardModel.label(gift.action))
    }

    @Test fun `no subscription at all offers «خرید» and says what is free`() {
        val f = face(sub(0, until = null, active = false))
        assertEquals(StatusKind.NONE, f.kind)
        assertEquals(StatusAction.BUY, f.action)
        assertNotNull("says offline dictation and typing are free", f.note)
    }

    @Test fun `the gift shows its name and a bar of what is left of its hour`() {
        val f = face(sub(45 * 60, trial = true))
        assertTrue(f.title, f.title.contains("هدیه"))
        assertEquals(0.75f, f.progress!!, 0.001f)
        val plan = face(sub(5 * 3600))
        assertNull("a plan has no bar (owner, 3 Dec)", plan.progress)
        assertTrue("the gift still says its minutes", f.amount!!.contains("دقیقه مانده"))
    }

    @Test fun `signed out the card invites to sign in`() {
        val f = face(null, signedIn = false)
        assertEquals(StatusKind.SIGNED_OUT, f.kind)
        assertEquals(StatusAction.SIGN_IN, f.action)
        assertEquals("ورود", StatusCardModel.label(f.action))
        val ended = face(null, signedIn = false, sessionEnded = true)
        assertEquals(StatusKind.SESSION_ENDED, ended.kind)
        assertEquals(StatusAction.SIGN_IN, ended.action)
    }

    @Test fun `while loading the last known status shows, marked as updating, never an empty card`() {
        val cached = face(sub(5 * 3600), refreshing = true)
        assertEquals(StatusKind.ACTIVE, cached.kind)
        assertTrue(cached.note!!, cached.note!!.contains("به‌روز"))
        val none = face(null, read = true, refreshing = true)
        assertEquals("nothing known yet: a loading card with words", StatusKind.LOADING, none.kind)
        assertTrue(none.title.isNotBlank())
    }

    @Test fun `a failed read keeps the last known status with a note, or says so with «دوباره»`() {
        val kept = face(sub(5 * 3600), read = false)
        assertEquals(StatusKind.ACTIVE, kept.kind)
        assertTrue(kept.note!!, kept.note!!.contains("به‌روز نشد"))
        val failed = face(null, read = false)
        assertEquals(StatusKind.FAILED, failed.kind)
        assertEquals(StatusAction.RETRY, failed.action)
        assertEquals("تلاش دوباره", StatusCardModel.label(failed.action))
    }

    @Test fun `minutes used and left - the gift knows both, a plan only what is left`() {
        val gift = StatusCardModel.minutes(sub(45 * 60, trial = true))
        assertEquals(15 * 60L, gift.first)
        assertEquals(45 * 60L, gift.second)
        val plan = StatusCardModel.minutes(sub(5 * 3600))
        assertNull("a plan's use is not sent", plan.first)
        assertEquals(5 * 3600L, plan.second)
    }

    @Test fun `the sign-in method is masked`() {
        assertEquals("۰۹۱۲×××۴۵۶۷", StatusCardModel.maskPhone("09121234567"))
        assertEquals("ma•••@gmail.com", StatusCardModel.maskEmail("mahdi@gmail.com"))
    }

    // Owner, 16 Dec 2026: the used-up package read «اشتراک ندارید» and did not ask to buy.
    @Test fun `a package used up within its period reads ended, not «no subscription»`() {
        val usedUp = DictationSubscription(false, 0, null, 0, 2, totalSeconds = 3600, periodEndsAt = far)
        val f = face(usedUp)
        assertEquals(StatusKind.ENDED, f.kind)
        assertTrue(f.warn)
        assertTrue(f.title, f.title.contains("تمام"))
        val over = face(usedUp.copy(periodEndsAt = "2027-01-10T10:00:00"))
        assertEquals("the period is over: nothing left to name", StatusKind.NONE, over.kind)
        assertEquals("never bought", StatusKind.NONE, face(sub(0, until = null, active = false)).kind)
    }

    // Owner, 16 Dec 2026: «تو اپدیت بعدی این چیزها را بشه از سمت سرور درست کرد».
    @Test fun `the server's card is shown as the server words it`() {
        val card = ServerCard("ended", true, "بسته تمام شد", "برای ادامه بسته بخرید.", "buy", "خرید بسته", "{}")
        val f = face(DictationSubscription(false, 0, null, 0, 2, totalSeconds = 3600, periodEndsAt = far, card = card))
        assertEquals(StatusKind.ENDED, f.kind)
        assertEquals("بسته تمام شد", f.title)
        assertEquals("برای ادامه بسته بخرید.", f.note)
        assertEquals(StatusAction.BUY, f.action)
        assertEquals("خرید بسته", f.button)
        assertTrue(f.warn)
        val unknown = face(sub(3600).copy(card = card.copy(kind = "new-kind", action = "new-action", warn = false)))
        assertEquals("an unknown kind still shows, as a plain card", StatusKind.ACTIVE, unknown.kind)
        assertEquals(StatusAction.DETAILS, unknown.action)
    }

    // Owner, 16 Dec 2026: «باید بفهمم و کال تو اکشن برای خرید بسته‌ی جدید داشته باشم… پروگرس بار سهمیه را ببینم که تموم شده و لاک شده».
    @Test fun `a plan with time left shows how much of the package is left, and turns yellow when low`() {
        // Owner, 16 Dec 2026: «one hour bought, 59 minutes left» as a bar.
        val f = face(sub(3540).copy(totalSeconds = 3600))
        assertEquals(3540f / 3600, f.progress!!, 0.001f)
        assertEquals(false, f.warn)
        val low = face(sub(300).copy(totalSeconds = 3600))
        assertEquals(300f / 3600, low.progress!!, 0.001f)
        assertTrue("low is yellow", low.warn)
        assertEquals("no size from the server, no bar", null, face(sub(3540)).progress)
    }

    @Test fun `a used-up package shows a full, locked quota bar and asks to buy a new one`() {
        val usedUp = DictationSubscription(false, 0, null, 0, 2, totalSeconds = 3600, periodEndsAt = far)
        val f = face(usedUp)
        assertTrue("locked", f.locked)
        assertEquals("the bar is full: all of it used", 1f, f.progress!!, 0.001f)
        assertEquals("۱ ساعت از ۱ ساعت مصرف شد", f.usage)
        assertEquals("خرید بسته‌ی تازه", f.button)
        val card = ServerCard("ended", true, "بسته تمام شد", "برای ادامه بسته بخرید.", "buy", "خرید بسته", "{}")
        val s = face(usedUp.copy(card = card))
        assertTrue(s.locked)
        assertEquals(1f, s.progress!!, 0.001f)
        assertEquals("۱ ساعت از ۱ ساعت مصرف شد", s.usage)
        assertEquals("the server's words win", "خرید بسته", s.button)
        val noSize = face(null, ended = "plan")
        assertTrue("an ended plan of unknown size is locked too", noSize.locked)
        assertNull("its size is not known: no usage line", noSize.usage)
        assertEquals("خرید بسته‌ی تازه", noSize.button)
        val live = face(sub(3600))
        assertTrue("a live plan is not locked", !live.locked)
    }

    @org.junit.Test fun `the account page has no second way to the subscriptions, but keeps buy and renew`() {
        org.junit.Assert.assertFalse(StatusCardModel.showsButton(StatusAction.DETAILS, onAccountPage = true))
        org.junit.Assert.assertTrue(StatusCardModel.showsButton(StatusAction.DETAILS, onAccountPage = false))
        org.junit.Assert.assertTrue(StatusCardModel.showsButton(StatusAction.RENEW, onAccountPage = true))
        org.junit.Assert.assertTrue(StatusCardModel.showsButton(StatusAction.BUY, onAccountPage = true))
    }
}
