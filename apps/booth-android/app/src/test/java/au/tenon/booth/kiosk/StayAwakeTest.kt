package au.tenon.booth.kiosk

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager
import java.time.Duration
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StayAwakeTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val screen = shadowOf(app.getSystemService(PowerManager::class.java))
    private var kiosk = true
    private val guard = StayAwake(app) { kiosk }

    @After fun stop() = guard.stop()

    private fun pressPower() {
        ShadowPowerManager.clearWakeLocks()
        screen.turnScreenOn(false)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun `wakes the screen in kiosk`() {
        guard.start()
        pressPower()
        assertNotNull(ShadowPowerManager.getLatestWakeLock())
    }

    @Test fun `lets the tablet sleep once staff have left kiosk`() {
        guard.start()
        kiosk = false
        pressPower()
        assertNull(ShadowPowerManager.getLatestWakeLock())
    }

    @Test fun `keeps trying until the screen is on, then stops`() {
        guard.start()
        pressPower()
        ShadowPowerManager.clearWakeLocks()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(StayAwake.RETRY_MS))
        assertNotNull(ShadowPowerManager.getLatestWakeLock())

        screen.turnScreenOn(true)
        ShadowPowerManager.clearWakeLocks()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(StayAwake.RETRY_MS * 3))
        assertNull(ShadowPowerManager.getLatestWakeLock())
    }
}
