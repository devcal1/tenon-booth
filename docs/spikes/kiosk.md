# Spike: kiosk lockdown (Device Owner + Lock Task)

**Status:** ✅ passing on the PRITOM M10_R04 (2026-12-14), after removing the screen-lock PIN and fixing two exit bugs.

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
| Boot to app after reboot, no keyguard | ✅ With screen lock = None: system up at ~47 s, app in front and LOCKED by ~52 s after power-on, no lock screen. (With a PIN set it stopped at the lock screen: the user stays `RUNNING_LOCKED` and app storage stays encrypted.) |
| Screen stays on while powered | ✅ `stay_on_while_plugged_in=7` |
| Escape via corner admin gesture works | ✅ |

## Issues found and fixed
1. **Screen lock must be None** on booth tablets (provisioning checklist). `setKeyguardDisabled` can't bypass a credential. Owner removed the PIN; boot-to-kiosk then passed.
2. **Exit left a black screen.** The app's always-on HOME filter kept it as home after exit, and a Device Owner app can't be force-stopped. Fix: HOME now lives on an `activity-alias` (`.KioskHome`) that is enabled only while in kiosk. (Recovery if ever needed: `adb shell cmd package set-home-activity com.android.launcher3/com.android.searchlauncher.SearchLauncher`.)
3. **App re-pinned itself after exit.** `lockTaskMode="if_whitelisted"` auto-pins the app while it's on the Lock Task allow-list. Fix: exit clears the allow-list (`setLockTaskPackages(admin, [])`).

Verified after the fixes: enter → reboot → boots into kiosk; exit → stock launcher is home; relaunching the app no longer locks.

## State left on the tablet
The spike app is **still Device Owner** (kiosk off, tablet usable normally). Remove it from the admin panel (**Remove Device Owner**) before another app becomes owner.

## Lessons for the real booth app (Stage 2)
- Provisioning checklist: no accounts, screen lock None, then `dpm set-device-owner`.
- Keep HOME on a toggleable alias; the exit path must clear the allow-list and hand HOME back.
- The 5-tap corner is a toggle and is fiddly; the real operator menu needs a PIN.
