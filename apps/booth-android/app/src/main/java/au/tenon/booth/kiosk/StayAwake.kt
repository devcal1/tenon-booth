package au.tenon.booth.kiosk

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager

/**
 * Turns the screen straight back on when someone presses the tablet's power button in kiosk.
 *
 * Android can't hide the button from the app, and a few seconds after the screen goes off it blocks
 * the app's network and stops the camera, so the booth would sit offline until someone woke it.
 * [wanted] is asked each time: with kiosk off, the button works normally and the tablet can sleep.
 */
class StayAwake(private val context: Context, private val wanted: () -> Boolean) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = wakeIfNeeded()
    }

    fun start() {
        context.registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        wakeIfNeeded() // started with the screen already off
    }

    fun stop() {
        context.unregisterReceiver(screenOff)
        handler.removeCallbacksAndMessages(null)
    }

    /** Wake the screen, and keep trying until it is on (or kiosk is turned off). */
    private fun wakeIfNeeded() {
        handler.removeCallbacksAndMessages(null)
        if (power.isInteractive || !wanted()) return
        // The window flags (turnScreenOn) only act when an activity starts, so this needs a wake lock.
        // The activity's own FLAG_KEEP_SCREEN_ON takes over once it's back in front.
        @Suppress("DEPRECATION")
        power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "tenon:power-button")
            .acquire(HOLD_MS)
        handler.postDelayed(::wakeIfNeeded, RETRY_MS)
    }

    companion object {
        const val HOLD_MS = 3_000L
        const val RETRY_MS = 2_000L
    }
}
