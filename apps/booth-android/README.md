# Booth app (Android)

Kotlin + Jetpack Compose kiosk app for the Android 15 tablet (1280x800, landscape).
Stage 0 camera and kiosk spikes: `spike/`, and `docs/spikes/camera.md` / `docs/spikes/kiosk.md`.

## Layout
| Module / package | What |
|---|---|
| `core/` (plain Kotlin, JVM tests) | `flow/` guest-flow state machine (`FlowMachine`, pure: state + event -> state + effects). `template/` print template JSON model, layout maths, QR. Templates in `core/src/main/resources/templates/` |
| `app/.../engine` | `BoothController` runs the machine and carries out its effects; `BoothViewModel` wires it up; `Settings` (operator menu) |
| `app/.../hw` | Hardware interfaces (camera, card reader, printer, lights) and the fakes used until each real part lands |
| `app/.../print` | `PrintRenderer` (template -> 1200x1800 sheet), `Looks` (the five filters), `AndroidComposer` |
| `app/.../data` | Room session store; photos in `files/sessions/<id>/` |
| `app/.../ui` | Big Mirror screens on a 1280x800 design canvas, operator PIN menu |

## Build and test
```
./gradlew :core:test :app:testDebugUnitTest   # all unit, render and screenshot tests
./gradlew :app:assembleDebug                  # app/build/outputs/apk/debug/app-debug.apk
```
Screenshot tests write the screens to `app/build/screens/` (and print sheets as `print-*.png`). They use the Stage 1 mockup photos from `review/stage1/photos/` when present.

Operator menu: tap the top-left corner 5 times, PIN `2580` (default; change at install).
