# Booth app (Android)



Kotlin + Jetpack Compose kiosk app for the Android 15 tablet (1280x800, landscape).

Stage 0 camera and kiosk spikes: `spike/`, and `docs/spikes/camera.md` / `docs/spikes/kiosk.md`.



## Layout

| Module / package | What |

|---|---|

| `core/` (plain Kotlin, JVM tests) | `flow/` guest-flow state machine (`FlowMachine`, pure: state + event -> state + effects). `template/` print template JSON model, layout maths, QR. Templates in `core/src/main/resources/templates/` |

| `app/.../engine` | `BoothController` runs the machine and carries out its effects; `BoothViewModel` wires it up; `Settings` (operator menu) |

| `app/.../hw` | Hardware interfaces (camera, card reader, printer, lights), `CameraXCamera` (front camera: live mirror, upright/mirrored stills, exposure and AE/AWB lock) and the fakes used until each real part lands |

| `app/.../kiosk` | Device Owner + Lock Task lockdown, boot-to-booth (ported from the Stage 0 spike); `StayAwake` turns the screen back on after a press of the power button while in kiosk |

| `app/.../print` | `PrintRenderer` (template -> 1200x1800 sheet), `PrintType` (Fredoka print fonts, bundled in `assets/fonts` with the OFL licence), `Looks` (the five filters), `AndroidComposer` |

| `app/.../data` | Room session store; photos in `files/sessions/<id>/` |

| `app/.../ui` | Big Mirror screens on a 1280x800 design canvas, operator PIN menu |



## Build and test

```

./gradlew :core:test :app:testDebugUnitTest   # all unit, render and screenshot tests

./gradlew :app:assembleDebug                  # app/build/outputs/apk/debug/app-debug.apk

```

Screenshot tests write the screens to `app/build/screens/` (and print sheets as `print-*.png`). They use the Stage 1 mockup photos from `review/stage1/photos/` when present.



Operator menu: tap the top-left corner 5 times, PIN `2580` (default; change at install). It also holds the camera

tuning (tablet/fake camera, brightness steps, lock exposure and white balance, mirror prints) and the kiosk controls

(leave/enter kiosk, remove Device Owner), the **Printer** (print agent address and token, or the fake printer; "Printer now" shows its state and prints left, and printer alerts appear under Alerts), a **Staff PIN** change (a red banner shows while it's still 2580) and

**Tests**: a test photo from the current camera (size and capture time shown) and test prints of each format using it.



## Provisioning a tablet

1. If the Stage 0 spike app is still Device Owner: open it, tap the top-left corner 5 times, **Remove Device Owner**, then `adb uninstall au.tenon.spike`.

2. Tablet: screen lock **None**, no accounts signed in (Device Owner needs none), USB debugging on.

3. `adb install -r app/build/outputs/apk/debug/app-debug.apk`

4. `adb shell dpm set-device-owner au.tenon.booth/.kiosk.AdminReceiver`

5. Launch Scooch. As Device Owner it grants itself the camera and locks the tablet (kiosk is on by default and comes back after a reboot). Staff can leave kiosk from the operator menu.

6. Open the operator menu and set a new Staff PIN.



If HOME is ever left pointing at the booth after leaving kiosk: `adb shell cmd package set-home-activity com.android.launcher3/com.android.searchlauncher.SearchLauncher`.


## Connect to the Scooch server (Stage 4)

1. On the server, make the booth and a one-time code (`POST /admin/booths`, then `POST /admin/booths/<id>/enrolment-code`; the portal does this from Stage 6).
2. On the booth: operator menu → **Server** → server address (e.g. `http://192.168.1.159:8640` on the LAN) and the code → **Connect**.
3. The booth then syncs every minute: health, settings, usage, sessions and photos. Venue, prices, template and staff PIN come from the server while connected. **Disconnect** goes back to the menu's own settings.
