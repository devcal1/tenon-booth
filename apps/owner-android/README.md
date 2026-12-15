# Scooch Admin (Android phone app)

The owner's phone app: every booth's health, the everyday admin controls, guest photos, and the full admin page. Kotlin + Jetpack Compose. Look: "Pocket Desk", `review/stage4a/index.html`. Stage 6A adds notifications, paper forecasts and stats to this app.

| File | What |
|---|---|
| `Api.kt` | The admin API under `/app` on the server (`apps/api/src/routes/phone.ts`), and which addresses are allowed |
| `Store.kt` | The phone's key (encrypted with the Android Keystore) and the last known booths. Guest photos are never written to the phone |
| `Admin.kt` | State and actions behind the screens |
| `Words.kt` | Status wording and rules, the same as the portal's `app.js`. Change both together |
| `ui/` | Screens. `AdminPage.kt` is the portal in a web view, let in by a 12-hour cookie instead of the key |

## Put it on your phone

Needs Android 11 or later, with the phone and this PC on the same Wi-Fi.

1. Phone: Settings → About phone → Software information → tap **Build number** 7 times. Then Settings → Developer options → **Wireless debugging** on.
2. First time, pair this PC: `powershell -ExecutionPolicy Bypass -File apps\owner-android\install.ps1 -Pair`
3. After that, for every update: `powershell -ExecutionPolicy Bypass -File apps\owner-android\install.ps1`

The script remembers your phone by its serial number and never installs on a device that has the booth app. It makes the signing key once, in `%USERPROFILE%\.scooch` (not in this repo). Keep a copy of that folder: without the key, an update means uninstalling the app and signing in again.

## Sign in

1. Admin page on the computer → **Phones** → **Add a phone**: you get a one-time code.
2. In the app, type the server's address, then the code. Use the public address, `api.scoochbooth.com.au`: it works at home and away. The server's Tailscale address (`100.…`) works too, with Tailscale on.

A lost phone: admin page → Phones → **Cut off**. A phone can't add or cut off phones.

## Build and test

```
./gradlew :app:testDebugUnitTest     # unit and screen tests; pictures in app/build/screens/
./gradlew :app:assembleDebug
```

With sample data: `pnpm db:up`, `pnpm --filter @tenon/api portal:dev`, then in an emulator sign in to `10.0.2.2:8641`.
