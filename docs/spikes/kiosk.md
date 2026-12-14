# Spike: kiosk lockdown (Device Owner + Lock Task)

**Status:** spike app built (`apps/booth-android/spike`); waiting for the tablet to be connected.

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
| `dpm set-device-owner` succeeds | _pending_ |
| Lock Task blocks home / recents / status bar / notifications | _pending_ |
| Boot to app after reboot, no keyguard | _pending_ |
| Screen stays on while powered | _pending_ |
| Escape via corner admin gesture works | _pending_ |

## Notes
- Production will provision with QR/`adb` once per tablet, and use Lock Task plus a PIN-protected operator menu (Stage 2). Remote updates come in Stage 8.
- Generic tablets sometimes ship OEM launchers or "optimisers" that kill background apps. Note anything like that here.
