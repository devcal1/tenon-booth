package au.tenon.booth.kiosk

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.provider.Settings
import au.tenon.booth.MainActivity

/*
 * Kiosk lockdown, ported from the Stage 0 spike (docs/spikes/kiosk.md): Device Owner + Lock Task,
 * the booth as HOME so it boots straight in, no status bar, no keyguard, screen on while powered.
 *
 * Provisioning (see apps/booth-android/README.md): screen lock None, no accounts, then
 *   adb shell dpm set-device-owner au.tenon.booth/.kiosk.AdminReceiver
 * On first launch as Device Owner the booth locks itself. Staff leave it from the operator menu.
 *
 * Lessons kept from the spike:
 *  - HOME is on a toggleable activity-alias (.KioskHome), enabled only in kiosk, so leaving hands HOME
 *    back to the stock launcher (a Device Owner app can't be force-stopped).
 *  - Leaving clears the Lock Task allow-list, or lockTaskMode="if_whitelisted" re-pins the app.
 */

class AdminReceiver : DeviceAdminReceiver()

/** Belt and braces: the booth is also the persistent HOME activity while in kiosk. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED && Kiosk.wanted(context) && Kiosk.isOwner(context)) {
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

/** What the operator menu sees. */
data class KioskStatus(val owner: Boolean, val locked: Boolean)

class Kiosk(private val activity: Activity) {
    private val dpm = activity.getSystemService(DevicePolicyManager::class.java)
    private val admin = ComponentName(activity, AdminReceiver::class.java)
    private val home = ComponentName(activity, "${activity.packageName}.KioskHome")

    val isOwner get() = dpm.isDeviceOwnerApp(activity.packageName)
    val inLockTask
        get() = activity.getSystemService(ActivityManager::class.java).lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
    val status get() = KioskStatus(isOwner, inLockTask)

    /** Called on start-up: as Device Owner the booth grants itself the camera and locks, unless staff turned kiosk off. */
    fun onStart() {
        if (!isOwner) return
        dpm.setPermissionGrantState(admin, activity.packageName, Manifest.permission.CAMERA, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
        if (wanted(activity)) enter()
    }

    /** Lock the tablet to the booth. Returns false if the booth isn't Device Owner. */
    fun enter(): Boolean {
        if (!isOwner) return false
        dpm.setLockTaskPackages(admin, arrayOf(activity.packageName))
        dpm.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_NONE)
        setHomeAlias(true)
        val filter = IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME); addCategory(Intent.CATEGORY_DEFAULT) }
        dpm.addPersistentPreferredActivity(admin, filter, home)
        dpm.setKeyguardDisabled(admin, true)
        dpm.setStatusBarDisabled(admin, true)
        dpm.setGlobalSetting(
            admin, Settings.Global.STAY_ON_WHILE_PLUGGED_IN,
            (BatteryManager.BATTERY_PLUGGED_AC or BatteryManager.BATTERY_PLUGGED_USB or BatteryManager.BATTERY_PLUGGED_WIRELESS).toString(),
        )
        setWanted(activity, true)
        if (!inLockTask) activity.startLockTask()
        return true
    }

    /** Release the lock and give HOME back. Stays off across reboots until staff turn it on again. */
    fun exit() {
        setWanted(activity, false)
        if (isOwner) {
            dpm.clearPackagePersistentPreferredActivities(admin, activity.packageName)
            setHomeAlias(false)
            dpm.setLockTaskPackages(admin, emptyArray())
            dpm.setKeyguardDisabled(admin, false)
            dpm.setStatusBarDisabled(admin, false)
        }
        if (inLockTask) activity.stopLockTask()
    }

    /** Leave kiosk and stop being Device Owner: the tablet goes back to normal. */
    fun removeOwner() {
        exit()
        if (isOwner) dpm.clearDeviceOwnerApp(activity.packageName)
    }

    private fun setHomeAlias(on: Boolean) = activity.packageManager.setComponentEnabledSetting(
        home,
        if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        PackageManager.DONT_KILL_APP,
    )

    companion object {
        private const val PREFS = "kiosk"
        private const val KEY = "wanted"

        fun isOwner(context: Context) = context.getSystemService(DevicePolicyManager::class.java).isDeviceOwnerApp(context.packageName)

        /** Kiosk is on by default once the booth is Device Owner; staff can turn it off. */
        fun wanted(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)

        private fun setWanted(context: Context, on: Boolean) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
    }
}
