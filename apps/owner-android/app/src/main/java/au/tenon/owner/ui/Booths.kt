package au.tenon.owner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import au.tenon.owner.*
import java.time.Instant

@Composable fun BoothList(s: UiState, now: Instant, banner: @Composable () -> Unit, open: (String) -> Unit) {
    val rows = sorted(s.booths, now)
    val look = rows.count { judge(it, now).st != St.Ok }
    Scroll {
        item { banner() }
        item {
            val state = if (!s.live) "" else if (look > 0) " · $look to look at" else " · all good"
            Heading("Booths", "${count(rows.size, "booth")} · ${rows.count { it.online }} online$state")
        }
        item {
            Panel("All booths", if (s.live) "Needs attention first" else "Last known") {
                if (rows.isEmpty()) Small("No booths yet. Add one in the full admin page, on the Server tab.", Modifier.padding(14.dp))
                rows.forEachIndexed { i, b ->
                    if (i > 0) Rule()
                    BoothRow(b, now, s.live) { open(b.id) }
                }
            }
        }
    }
}

@Composable private fun BoothRow(b: Booth, now: Instant, live: Boolean, onClick: () -> Unit) {
    val j = judge(b, now)
    val edge = if (j.st == St.Ok) Color.Transparent else if (live) j.st.colour else C.Edge
    Column(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
            .drawBehind { drawRect(edge, Offset.Zero, Size(4.dp.toPx(), size.height)) }.padding(14.dp, 10.dp),
        Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(b.name, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            b.lastSeenAt?.let { Small(if (live) "seen ${ago(it, now)}" else "at ${clock(it)}") }
        }
        if (j.st != St.Ok) Mark(j.st, j.head, live)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val (cs, ct) = connection(b)
            val (ps, pt) = printer(b)
            Mark(cs, ct, live, 13, Modifier.weight(1.2f))
            Mark(ps, pt, live, 13, Modifier.weight(1.3f))
            Row(Modifier.weight(1f), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                b.mediaLeft?.let { PaperBar(paperState(b), it, b.mediaTotal, live) }
                Text(b.mediaLeft?.toString() ?: "–", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
            Battery(b, live, Modifier.weight(.75f))
        }
    }
}

@Composable private fun Battery(b: Booth, live: Boolean, modifier: Modifier = Modifier) {
    val low = b.batteryPct != null && b.batteryPct < LOW_BATTERY
    Text(b.batteryPct?.let { "$it%${if (low) " low" else ""}" } ?: "–", modifier, if (low && live && b.online) C.Warn else C.Ink, 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
}

// ---------------------------------------------------------------- one booth

enum class BoothTask { Code, Rename, Pin, CutOff }

@Composable fun BoothPage(b: Booth, s: UiState, now: Instant, banner: @Composable () -> Unit, open: (BoothTask) -> Unit) {
    val j = judge(b, now)
    Scroll {
        item { banner() }
        if (s.live) item { Banner(j.st, j.head, j.say) }
        item {
            Panel("Health", b.lastSeenAt?.let { if (s.live && b.online) "Updated ${ago(it, now)}" else "Last known, ${stamp(it)}" } ?: "No report yet") { Health(b, s.live) }
        }
        item {
            Panel {
                Go("Connection code", "To connect or replace the tablet", s.live) { open(BoothTask.Code) }
                Rule()
                Go("Name and venue", "${b.venueName ?: "No venue"} · rename or move", s.live) { open(BoothTask.Rename) }
                Rule()
                Go("Staff PIN", "Set a new one for the tablet’s staff menu", s.live) { open(BoothTask.Pin) }
                Rule()
                Go("Cut this booth off…", if (b.liveKeys > 0) "If the tablet is lost or stolen" else "It has no live key", s.live && b.liveKeys > 0, danger = true) { open(BoothTask.CutOff) }
            }
        }
    }
}

@Composable private fun Health(b: Booth, live: Boolean) {
    val (cs, ct) = connection(b)
    val (ps, pt) = printer(b)
    val key = if (b.liveKeys > 0) St.Ok to "Live" else if (b.lastSeenAt != null) St.Bad to "Cut off" else St.Off to "None"
    val facts: List<Pair<String, @Composable () -> Unit>> = listOf(
        "Connection" to { Mark(cs, ct, live, 15) },
        "Printer" to {
            Column {
                Mark(ps, pt, live, 15)
                if (b.printerProblem != null) Small(problemText(b.printerProblem))
            }
        },
        "Paper left" to {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                b.mediaLeft?.let { PaperBar(paperState(b), it, b.mediaTotal, live, 40.dp) }
                Value(b.mediaLeft?.let { left -> "$left" + (b.mediaTotal?.let { " of $it" } ?: "") } ?: "–")
            }
        },
        "Battery" to { Battery(b, live) },
        "Mode" to { Value(MODES[b.mode] ?: "–") },
        "Kiosk lock" to { Value(when (b.kiosk) { true -> "On"; false -> "Off"; null -> "–" }) },
        "Free disk" to { Value(b.freeDiskMb?.let { "%.1f GB".format(it / 1024f) } ?: "–") },
        "Sessions waiting" to { Value(b.pendingUploads?.toString() ?: "–") },
        "App version" to { Value(b.appVersion ?: "–") },
        "Key" to { Mark(key.first, key.second, live, 15) },
    )
    Column(Modifier.padding(14.dp, 12.dp), Arrangement.spacedBy(12.dp)) {
        facts.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                pair.forEach { (label, value) ->
                    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                        Text(label.uppercase(), color = C.Muted, fontSize = 11.sp, letterSpacing = .04.em)
                        value()
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- its controls

@Composable fun RenamePage(admin: Admin, b: Booth, s: UiState, done: () -> Unit) = Form("Name and venue", done, b.name) {
    var name by rememberSaveable { mutableStateOf(b.name) }
    var venue by rememberSaveable { mutableStateOf(b.venueId) }
    Field("Booth name", name, hint = "The booth shows its new name at its next sync.", keyboard = KeyboardOptions(KeyboardCapitalization.Words)) { name = it.take(60) }
    Panel("Venue") {
        (s.venues.map { it.id to it.name } + (null to "No venue")).forEachIndexed { i, (id, label) ->
            if (i > 0) Rule()
            Row(Modifier.fillMaxWidth().clickable(role = Role.RadioButton) { venue = id }.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(venue == id, { venue = id })
                Text(label, fontSize = 16.sp)
            }
        }
    }
    Small("Moving a booth keeps its id, sessions and history.")
    Save("Save", name.isNotBlank() && s.live, done) { admin.change("Saved. The booth picks it up at its next sync.") { rename(b.id, name.trim(), venue) } }
}

@Composable fun PinPage(admin: Admin, b: Booth, s: UiState, done: () -> Unit) = Form("Staff PIN", done, b.name) {
    var pin by remember { mutableStateOf("") }
    Field("New PIN", pin, hint = "4 to 8 digits, not 2580. The booth picks it up at its next sync.", keyboard = KeyboardOptions(keyboardType = KeyboardType.Number)) {
        pin = it.filter(Char::isDigit).take(8)
    }
    Save("Set PIN", pin.length >= 4 && s.live, done) { admin.change("PIN set.") { setPin(b.id, pin) } }
}

@Composable fun CodePage(admin: Admin, b: Booth, s: UiState, done: () -> Unit) = Form("Connection code", done, b.name) {
    var code by remember { mutableStateOf<Code?>(null) }
    val c = code
    if (c == null) {
        Body(
            if (b.liveKeys > 0) "This booth is already connected. You only need a code to connect a different tablet, or to reconnect this one. When the code is used, the tablet connected now is cut off."
            else "The code connects a tablet to this booth. It works once, for 24 hours.",
        )
        Save(if (b.liveKeys > 0) "Make a code anyway" else "Make a code", s.live, {}) { admin.change(null) { code = connectionCode(b.id) } }
    } else {
        Body("On the tablet: tap the top-left corner 5 times, enter the staff PIN, and find Server. Type this address and code, then tap Connect.")
        val address = s.seen?.status?.boothServerUrl
        if (address != null) Text(address, Modifier.fillMaxWidth(), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, textAlign = TextAlign.Center)
        else Small("The address tablets use isn’t set yet. Set it in the full admin page.")
        Panel { Text(c.code, Modifier.fillMaxWidth().padding(vertical = 20.dp), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 38.sp, textAlign = TextAlign.Center) }
        Small("Works once. Valid until ${stamp(c.expiresAt)}.")
        Btn("Done", Modifier.fillMaxWidth(), Kind.Main, onClick = done)
    }
}

/** A question in a bottom sheet. The safe button is lowest, where the thumb rests. */
@Composable fun Ask(title: String, points: List<String>, go: String, keep: String, done: () -> Unit, run: suspend () -> String?) =
    Column(Modifier.fillMaxWidth().padding(16.dp, 0.dp, 16.dp, 16.dp), Arrangement.spacedBy(10.dp)) {
        Text(title, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp)
        points.forEach { Row { Text("•  ", fontSize = 15.sp); Body(it) } }
        Save(go, true, done, Kind.Danger, run)
        Btn(keep, Modifier.fillMaxWidth(), onClick = done)
    }

@Composable fun CutOff(admin: Admin, b: Booth, done: () -> Unit) = Ask(
    "Cut off ${b.name}?",
    listOf("Its key stops working straight away, so it can no longer sync.", "Sessions and photos already here are kept.", "To bring it back, make a new connection code and type it on the tablet."),
    "Cut it off", "Keep it connected", done,
) { admin.change("${b.name} is cut off.") { cutOff(b.id) } }
