package app.getmirza.keyboard.full

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Owner, 19 Dec 2026: «لحن‌یاد» is on by default; a choice the person made is kept. */
@RunWith(RobolectricTestRunner::class)
@Config(application = MirzaBackspaceTest.TestApp::class, sdk = [34])
class MirzaToneDefaultTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Before @After
    fun clean() { context.getSharedPreferences("mirza_tone", Context.MODE_PRIVATE).edit().clear().commit() }

    @Test
    fun `a new install has it on and an off the person chose stays off`() {
        MirzaToneStore.load(context)
        assertTrue("on with nothing stored", MirzaToneStore.on)
        MirzaToneStore.setOn(context, false)
        MirzaToneStore.load(context)
        assertFalse("the person's off is kept", MirzaToneStore.on)
        MirzaToneStore.setOn(context, true)
        MirzaToneStore.load(context)
        assertTrue(MirzaToneStore.on)
    }
}
