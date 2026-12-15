package au.tenon.owner

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import au.tenon.owner.ui.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.util.TimeZone

/** Draws the main screens at phone size into app/build/screens/, with invented booths. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class ScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = File("build/screens").apply { mkdirs() }
    init { TimeZone.setDefault(TimeZone.getTimeZone("Australia/Sydney")) }

    private val now = Instant.parse("2026-12-15T04:42:00Z")
    private fun booth(n: Int, place: String, secondsAgo: Long, state: String = "ready", problem: String? = null, left: Int = 114, battery: Int = 100, online: Boolean = true) = Booth(
        "bth_K7QW3T8RX$n", "Booth $n · $place", n, "v", place, online, 1, now.minusSeconds(secondsAgo).toString(), "0.3.3", state, problem, left, 150,
        if (state == "needs_staff") "DigitalOnlyToday" else "Normal", true, 39_600, battery, 0,
    )
    private val six = listOf(
        booth(1, "Scooch HQ", 20), booth(2, "Wobbly Pins", 45, "needs_staff", "paper_jam", 61, 96), booth(3, "Velvet Reel", 12, left = 18, battery = 88),
        booth(4, "Wobbly Pins bar", 7_440, left = 67, battery = 23, online = false), booth(5, "Moonlight Mini Golf", 8, "busy", left = 96, battery = 74), booth(6, "Saltbush Social", 31, left = 140),
    )
    private val venues = listOf(Venue("v", "Wobbly Pins", "Australia/Sydney", Prices(600, 800, 300, 300), 2), Venue("w", "Velvet Reel", "Australia/Perth"), Venue("x", "Moonlight Mini Golf", "Australia/Sydney"))
    private val status = ServerStatus("0.6.0", now.toString(), "https://booths.example", BackupStatus("ok", "2026-12-14T15:45:00Z"))
    private fun state(booths: List<Booth>, trouble: Trouble? = null) = UiState(
        Link("http://100.64.0.1:8640", "phn_0.k", 0), Snapshot(status, booths, venues), trouble = trouble, fresh = true,
        troubleText = if (trouble == null) "" else "This phone needs your home Wi-Fi or Tailscale.",
    )
    private val admin = Admin(Store(ApplicationProvider.getApplicationContext(), PlainCipher), UiState())

    private fun shot(name: String, content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent { ScoochTheme(content) }
        repeat(4) { Thread.sleep(50); rule.mainClock.advanceTimeBy(100) }
        rule.waitForIdle()
        val root = rule.activity.findViewById<ViewGroup>(android.R.id.content)
        val img = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { root.draw(Canvas(img)) }
        File(out, "$name.png").outputStream().use { img.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun booths() = shot("1-booths") { BoothList(state(six), now, {}) {} }
    @Test fun booth() = shot("2-booth") { BoothPage(six[1], state(six), now, {}) {} }
    @Test fun cutOff() = shot("3-cut-off") { Surface(color = Color.White) { CutOff(admin, six[3]) {} } }
    @Test fun venues() = shot("4-venues") {
        VenuesPage(admin, state(six), venues[0], VenueDetail(venues[0].prices!!,
            listOf(BoothEvent("e", "Staff Christmas party", Instant.now().minusSeconds(3600).toString(), Instant.now().plusSeconds(9000).toString(), true),
                BoothEvent("f", "Friday Glow Bowl", Instant.now().plusSeconds(260_000).toString(), Instant.now().plusSeconds(278_000).toString())),
            listOf(Promo("p", "GLOW20", "percent", 20, "v", 3, 50, "2026-12-31T12:59:00Z"), Promo("q", "MATES", "free"))), {}, {}) {}
    }
    @Test fun signInAddress() = shot("5-sign-in-1") { SignIn(admin) }
    @Test fun signInCode() = shot("5-sign-in-2") { SignIn(admin, "http://100.64.0.1:8640") }
    @Test fun unreachable() = shot("6-unreachable") {
        BoothList(state(six, Trouble.Unreachable), now, { Banner(St.Warn, "Can’t reach the server", "This phone needs your home Wi-Fi or Tailscale. What you see is from ${stamp(status.time)}.", "Try again") }) {}
    }
    @Test fun server() = shot("7-server") { ServerPage(admin, state(six), now, true, {}, {}) {} }
    @Test fun bigText() = shot("8-booth-offline") { BoothPage(six[3], state(six), now, {}) {} }
}
