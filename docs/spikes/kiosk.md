# Spike: kiosk lockdown (Device Owner + Lock Task)

**Status:** mostly passing on the PRITOM M10_R04 (2026-12-14). Issues below.

## Goal
Show that our app can own the tablet: it is set as Device Owner, pinned with Lock Task (no home, recents, status bar or notifications), boots straight into the app after a power cut, and keeps the screen on while powered.

## Steps
1. Tablet: **Settings → About → tap Build number 7×** → Developer options → **USB debugging on**. Connect it to the PC by USB and accept the RSA prompt.
2. Device Owner can only be set while **no accounts** are signed in (no Google account etc.). If the command below says accounts exist, remove them (or factory reset and skip account setup).
3. From `apps/booth-android/spike`:
   ```
   ./gradlew installDebug
   adb shell dpm set-device-owner au.tenon.spike/.AdminReceiver
   ```
4. In the app: **Enter kiosk**. Then try to escape (home, back, swipe up, pull down the status bar, power-button menu).
5. Pull the power / reboot: the app should come back on its own with no lock screen.
6. Admin panel: tap the **top-left corner 5×**. **Exit kiosk** releases the lock; **Remove Device Owner** returns the tablet to normal.

## Results
| Check | Result |
|---|---|
| `dpm set-device-owner` succeeds | ✅ (0 accounts, single user) |
| Lock Task blocks home / recents / status bar / notifications | ✅ `mLockTaskModeState=LOCKED`, all escapes stayed in app |
| Boot to app after reboot, no keyguard | ⚠️ Boot took ~85 s and stopped at the lock screen, because the tablet has a **screen-lock PIN/pattern**: the user stays `RUNNING_LOCKED` and app storage stays encrypted. After unlocking, the app came back as home and re-entered Lock Task by itself. |
| Screen stays on while powered | ✅ `stay_on_while_plugged_in=7` |
| Escape via corner admin gesture works | ✅ |

## Issues
1. **Screen lock must be None** on booth tablets (provisioning checklist). `setKeyguardDisabled` can't bypass a credential.
2. **Spike bug: "Exit kiosk" left a black screen.** It cleared our persistent HOME preference, but the app stayed the chosen home and a Device Owner app can't be force-stopped. Recovered with `adb shell cmd package set-home-activity com.android.launcher3/com.android.searchlauncher.SearchLauncher`. The real app's exit path must hand HOME back to the stock launcher explicitly.
3. The spike app is **still Device Owner** on the tablet (kiosk off). Remove it from the admin panel (**Remove Device Owner**) before another app becomes owner.

## Notes
- Production will provision with QR/`adb` once per tablet, and use Lock Task plus a PIN-protected operator menu (Stage 2). Remote updates come in Stage 8.
- Generic tablets sometimes ship OEM launchers or "optimisers" that kill background apps. Note anything like that here.
