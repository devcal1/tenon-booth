package au.tenon.booth.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import au.tenon.booth.core.template.Qr
import au.tenon.booth.engine.BoothViewModel
import au.tenon.booth.engine.Settings
import au.tenon.booth.engine.TestPhoto
import au.tenon.booth.core.flow.Product
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import kotlinx.coroutines.launch
import au.tenon.booth.kiosk.KioskStatus
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private enum class Overlay { None, Pin, Menu }

/** Kiosk and camera status for the operator menu, supplied by the activity. */
interface KioskControls {
    fun status(): KioskStatus
    /** False if the booth isn't Device Owner. */
    fun enter(): Boolean
    fun exit()
    fun removeOwner()
    /** Why the real camera isn't running, or null. */
    fun cameraProblem(): String?
}

@Composable
fun BoothApp(vm: BoothViewModel, kiosk: KioskControls) {
    val controller by vm.controller.collectAsState()
    val state by controller.state.collectAsState()
    val sheet by controller.sheet.collectAsState()
    val settings by vm.settings.collectAsState()
    var overlay by remember { mutableStateOf(Overlay.None) }

    val env = ScreenEnv(
        send = controller::send,
        photo = vm.store::photo,
        sheet = sheet,
        prices = settings.prices,
        freeEvent = settings.freeEvent,
        galleryUrl = { Qr.galleryUrl(settings.galleryBase, it) },
        recompose = controller::recompose,
        livePreview = if (settings.realCamera) ({ CameraLive(vm.cameraX) }) else ({ FakeLive() }),
    )

    DesignCanvas {
        Screen(state, env)
        OperatorCorner { overlay = Overlay.Pin }
        when (overlay) {
            Overlay.Pin -> PinPad(settings::pinMatches, onCancel = { overlay = Overlay.None }) { overlay = Overlay.Menu }
            Overlay.Menu -> OperatorMenu(vm, kiosk, vm.localSettings.collectAsState().value, settings, onClose = { overlay = Overlay.None })
            Overlay.None -> {}
        }
    }
}

/** Hidden way in for staff: tap the top-left corner five times within three seconds. */
@Composable
private fun OperatorCorner(open: () -> Unit) {
    var taps by remember { mutableIntStateOf(0) }
    var first by remember { mutableLongStateOf(0L) }
    Box(Modifier.at(0, 0, 110, 110).tap {
        val now = System.currentTimeMillis()
        if (now - first > 3_000) { first = now; taps = 0 }
        if (++taps >= 5) { taps = 0; open() }
    })
}

@Composable
private fun PinPad(matches: (String) -> Boolean, onCancel: () -> Unit, onOk: () -> Unit) {
    var entered by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    // Leave the pad on its own if nobody uses it (a guest found the corner).
    LaunchedEffect(entered) { delay(20_000); onCancel() }
    Box(Modifier.fillMaxSize().background(Color(0xE60A0812)).tap {}, contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(520.dp).clip(RoundedCornerShape(24.dp)).background(Th.bg).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Staff only", style = body(30, Th.fg, FontWeight.Bold))
            Box(Modifier.fillMaxWidth().height(76.dp).clip(RoundedCornerShape(12.dp)).background(Th.surf), contentAlignment = Alignment.Center) {
                Text(if (wrong) "Try again" else "•".repeat(entered.length), style = body(44, if (wrong) Th.bad else Th.fg, FontWeight.Bold))
            }
            val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "✕", "0", "OK")
            for (row in keys.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (k in row) Box(
                    Modifier.width(146.dp).height(80.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (k == "OK") Th.acc else Th.surf)
                        .clickable {
                            wrong = false
                            when (k) {
                                "✕" -> if (entered.isEmpty()) onCancel() else entered = entered.dropLast(1)
                                "OK" -> if (matches(entered)) onOk() else { wrong = true; entered = "" }
                                else -> if (entered.length < 8) entered += k
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) { Text(k, style = body(34, if (k == "OK") Th.onAcc else Th.fg, FontWeight.Bold)) }
            }
        }
    }
}

@Composable
private fun OperatorMenu(vm: BoothViewModel, kiosk: KioskControls, saved: Settings, running: Settings, onClose: () -> Unit) {
    val cloud by vm.cloud.status.collectAsState()
    val fromServer = cloud.link != null
    var s by remember(saved) { mutableStateOf(saved) }
    var newPin by remember { mutableStateOf("") }
    val controller by vm.controller.collectAsState()
    val alerts by controller.alerts.collectAsState()
    val printer by controller.printer.collectAsState()
    val today = produceState("…", saved) {
        val midnight = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }.timeInMillis
        val dao = vm.storeDao()
        value = "${dao.countSince(midnight)} sessions · ${money(dao.takingsSince(midnight))} taken today"
    }.value

    Box(Modifier.fillMaxSize().background(Th.bg).tap {}) {
        Row(Modifier.fillMaxSize().padding(40.dp), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
            Column(Modifier.width(560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Operator menu", style = body(40, Th.fg, FontWeight.Bold))
                cloud.link?.let { Text("${it.boothName}  ·  ${it.boothId}", style = body(22, Th.fg, FontWeight.SemiBold)) }
                Text(today, style = body(24, Th.acc, FontWeight.SemiBold))
                if (running.defaultPin) Text(
                    "The PIN is still the default 2580, which anyone can look up. Set a new one under Staff PIN.",
                    Modifier.clip(RoundedCornerShape(12.dp)).background(Th.bad).padding(14.dp), style = body(20, Color.White, FontWeight.SemiBold),
                )
                if (fromServer) {
                    Section("Venue and prices (set on the server)")
                    Text(
                        listOf(
                            "Venue: ${running.venueName}" + (running.tagline.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                            "Event: ${running.eventLine.ifBlank { "none (today's date)" }}" + (if (running.freeEvent) " · host pays" else ""),
                            "Template: ${if (running.template == "gallery") "Gallery" else "Doorway"}" + (if (running.whiteLabel) " · white-label" else ""),
                            "Prices: Twin Cards ${money(running.twinCardsCents)} · Postcard ${money(running.postcardCents)} · Digital ${money(running.digitalCents)} · extra copy ${money(running.extraCopyCents)}",
                        ).joinToString("\n"),
                        style = body(20, Th.fg),
                    )
                } else {
                Section("Print template")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Choice("Doorway", s.template == "door") { s = s.copy(template = "door") }
                    Choice("Gallery", s.template == "gallery") { s = s.copy(template = "gallery") }
                }
                Section("Venue")
                Field("Venue name", s.venueName) { s = s.copy(venueName = it) }
                Field("Tagline", s.tagline) { s = s.copy(tagline = it) }
                Field("Event line (blank = today's date)", s.eventLine) { s = s.copy(eventLine = it) }
                Toggle("White-label (no “by Scooch”)", s.whiteLabel) { s = s.copy(whiteLabel = it) }
                Toggle("Free event (host pays)", s.freeEvent) { s = s.copy(freeEvent = it) }
                }
                Section("Camera")
                Toggle("Use the tablet camera (off = fake camera)", s.realCamera) { s = s.copy(realCamera = it) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Brightness (exposure steps)", Modifier.weight(1f), style = body(22, Th.fg))
                    Choice("−", false) { s = s.copy(exposureSteps = (s.exposureSteps - 1).coerceAtLeast(-12)) }
                    Text(if (s.exposureSteps > 0) "+${s.exposureSteps}" else "${s.exposureSteps}", style = body(26, Th.fg, FontWeight.Bold))
                    Choice("+", false) { s = s.copy(exposureSteps = (s.exposureSteps + 1).coerceAtMost(12)) }
                }
                Toggle("Lock exposure and white balance", s.lockAeAwb) { s = s.copy(lockAeAwb = it) }
                Toggle("Mirror prints (match the screen)", s.mirrorPrints) { s = s.copy(mirrorPrints = it) }
                Section("Staff PIN")
                if (running.pinHash != null) Text("Set on the server. A PIN typed here is only used if the server's is removed.", style = body(18, Th.mut))
                Field("New PIN (4–8 digits, blank = keep)", newPin) { v -> newPin = v.filter(Char::isDigit).take(8) }
                if (newPin.isNotEmpty() && !Settings.validPin(newPin)) Text(
                    if (newPin == Settings.DEFAULT_PIN) "Pick something other than the default." else "Use 4 to 8 digits.",
                    style = body(18, Th.bad),
                )
                Section("Printer")
                Toggle("Use the print agent (off = fake printer)", s.usePrintAgent) { s = s.copy(usePrintAgent = it) }
                Field("Print agent address (e.g. http://192.168.1.50:8631)", s.printAgentUrl) { s = s.copy(printAgentUrl = it.trim()) }
                Field("Print agent token", s.printAgentToken, secret = true) { s = s.copy(printAgentToken = it.trim()) }
                Section("Fake hardware (until the real parts are connected)")
                Toggle("Card is declined", s.fakeDecline) { s = s.copy(fakeDecline = it) }
                Toggle("Camera fails", s.fakeCameraFail) { s = s.copy(fakeCameraFail = it) }
                Toggle("Printer is out of media", s.fakePrinterDown) { s = s.copy(fakePrinterDown = it) }
                Toggle("Media runs out after one sheet", s.fakeMediaRunsOutAfter == 1) { s = s.copy(fakeMediaRunsOutAfter = if (it) 1 else -1) }
                Toggle("Fast demo (quicker card and printer)", s.fastDemo) { s = s.copy(fastDemo = it) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Cta("Save & close", size = 28) {
                        if (newPin.isEmpty() || Settings.validPin(newPin)) {
                            vm.update(if (newPin.isEmpty()) s else s.copy(pin = newPin)); onClose()
                        }
                    }
                    Cta("Cancel", ghost = true, size = 28, onClick = onClose)
                }
                Text("Saving restarts the booth at the attract screen.", style = body(18, Th.mut))
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Section("Printer now")
                    val p = printer
                    Text(
                        when {
                            p == null -> "Checking…"
                            p.ready && p.low -> "Paper low: ${p.describe()}. Load a new roll soon."
                            p.ready -> p.describe().replaceFirstChar(Char::uppercase) + "."
                            else -> p.describe().replaceFirstChar(Char::uppercase) + ". Prints are paused: the booth is selling digital only."
                        },
                        style = body(22, when { p == null -> Th.mut; !p.ready -> Th.bad; p.low -> Th.warn; else -> Th.ok }, FontWeight.SemiBold),
                    )
                    Section("Alerts")
                    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.ENGLISH) }
                    if (alerts.isEmpty()) Text("None since start-up.", style = body(20, Th.mut))
                    for (a in alerts.reversed().take(20)) Text("${fmt.format(Date(a.at))}  ${a.reason}" + (a.sessionId?.let { "  ($it)" } ?: ""), style = body(18, Th.fg))
                    ServerSection(vm, cloud)
                    KioskSection(kiosk)
                    TestSection(vm)
                }
            }
        }
    }
}

/** Connect the booth to the Scooch server with the one-time code, and see how syncing is going. */
@Composable
private fun ServerSection(vm: BoothViewModel, st: au.tenon.booth.cloud.CloudStatus) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(st.link?.serverUrl ?: "https://") }
    var code by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var confirmForget by remember { mutableStateOf(false) }
    val fmt = remember { SimpleDateFormat("d MMM HH:mm:ss", Locale.ENGLISH) }
    Section("Server")
    val link = st.link
    if (link == null) {
        Text("Not connected. Make a code for this booth on the server, then type the address and code here.", style = body(20, Th.fg))
        Field("Server address (e.g. https://api.scoochbooth.com.au)", url) { url = it.trim() }
        Field("Connection code (e.g. 7K2Q-X9M4)", code) { code = it.uppercase().filter { c -> c.isLetterOrDigit() || c == '-' }.take(9) }
        Choice(if (busy) "Connecting…" else "Connect", false) {
            if (busy) return@Choice
            busy = true; note = ""
            scope.launch {
                note = try { "Connected as ${vm.cloud.enrol(url, code)}. Getting its settings…".also { vm.cloud.syncOnce() } }
                catch (c: CancellationException) { throw c }
                catch (t: Throwable) { "Couldn't connect: ${t.message}" }
                busy = false
            }
        }
    } else {
        Text(
            when {
                st.revoked -> "Cut off by the server (key revoked or booth re-enrolled). Disconnect and connect again with a new code."
                st.lastError != null -> st.lastError
                st.lastSync == 0L -> "Connected, not synced yet."
                else -> "Synced ${fmt.format(Date(st.lastSync))}."
            },
            style = body(20, when { st.revoked || st.lastError != null -> Th.bad; else -> Th.ok }, FontWeight.SemiBold),
        )
        Text("Server: ${link.serverUrl}", style = body(18, Th.mut))
        Text("Waiting to send: ${st.waitingEvents} events, ${st.waitingSessions} sessions, photos of ${st.waitingUploads} sessions", style = body(18, Th.mut))
        Text("Photos are deleted from this tablet ${au.tenon.booth.data.SessionStore.KEEP_SENT_DAYS} days after they're sent.", style = body(18, Th.mut))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Choice(if (st.busy || busy) "Syncing…" else "Sync now", false) {
                if (busy) return@Choice
                busy = true
                scope.launch { vm.cloud.syncOnce(); busy = false }
            }
            Choice(if (confirmForget) "Tap again to disconnect" else "Disconnect", confirmForget) {
                if (!confirmForget) confirmForget = true else { vm.disconnectCloud(); confirmForget = false; note = "Disconnected. Local settings are used again." }
            }
        }
    }
    if (note.isNotEmpty()) Text(note, style = body(18, Th.acc))
}

@Composable
private fun KioskSection(kiosk: KioskControls) {
    var st by remember { mutableStateOf(kiosk.status()) }
    var note by remember { mutableStateOf("") }
    var confirmRemove by remember { mutableStateOf(false) }
    val camera = kiosk.cameraProblem()
    Section("Kiosk and camera")
    Text(
        when {
            !st.owner -> "Not Device Owner: the tablet isn't locked. See the provisioning steps in the README."
            st.locked -> "Kiosk on: the tablet is locked to the booth."
            else -> "Kiosk off: staff can use the tablet normally."
        },
        style = body(20, Th.fg),
    )
    Text(if (camera == null) "Camera: running" else "Camera: $camera", style = body(20, if (camera == null) Th.mut else Th.bad))
    if (note.isNotEmpty()) Text(note, style = body(18, Th.acc))
    if (st.owner) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (st.locked) Choice("Leave kiosk", false) { kiosk.exit(); st = kiosk.status(); note = "Kiosk off until you turn it on again." }
        else Choice("Enter kiosk", false) { kiosk.enter(); st = kiosk.status(); note = "" }
        Choice(if (confirmRemove) "Tap again to remove" else "Remove Device Owner", confirmRemove) {
            if (!confirmRemove) confirmRemove = true
            else { kiosk.removeOwner(); st = kiosk.status(); confirmRemove = false; note = "Device Owner removed. Re-provision with adb to lock again." }
        }
    }
}

/** Test photo (camera tuning under the cabinet light) and test prints. Only while the booth is idle. */
@Composable
private fun TestSection(vm: BoothViewModel) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var photo by remember { mutableStateOf<TestPhoto?>(null) }
    val image = remember(photo) {
        photo?.let { BitmapFactory.decodeFile(it.file.path, BitmapFactory.Options().apply { inSampleSize = 2 })?.asImageBitmap() }
    }
    fun run(label: String, block: suspend () -> String) {
        if (busy) return
        if (!vm.isIdle) { note = "Wait until the booth is back on the attract screen."; return }
        busy = true; note = "$label…"
        scope.launch {
            note = try { block() } catch (c: CancellationException) { throw c } catch (t: Throwable) { "$label failed: ${t.message}" }
            busy = false
        }
    }
    Section("Tests")
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Choice("Test photo", false) {
            run("Taking a photo") { vm.testPhoto().also { photo = it }.let { "${it.width}×${it.height}, ${it.millis} ms" } }
        }
        Choice("Print Twin Cards", false) { run("Printing") { vm.testPrint(Product.TwinCards) } }
        Choice("Print Postcard", false) { run("Printing") { vm.testPrint(Product.Postcard) } }
    }
    Text("Prints use the last test photo in every frame.", style = body(17, Th.mut))
    if (note.isNotEmpty()) Text(note, style = body(20, Th.acc))
    image?.let { Image(it, "Test photo", Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Fit) }
}

@Composable private fun Section(t: String) = Text(t.uppercase(), Modifier.padding(top = 10.dp), style = body(17, Th.mut, FontWeight.Bold))

@Composable
private fun Choice(label: String, on: Boolean, pick: () -> Unit) = Box(
    Modifier.clip(RoundedCornerShape(14.dp)).background(if (on) Th.acc else Th.surf).clickable(onClick = pick).padding(horizontal = 22.dp, vertical = 14.dp),
) { Text(label, style = body(24, if (on) Th.onAcc else Th.fg, FontWeight.Bold)) }

@Composable
private fun Toggle(label: String, on: Boolean, set: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
) {
    Text(label, Modifier.weight(1f), style = body(22, Th.fg))
    Switch(on, set, colors = SwitchDefaults.colors(checkedTrackColor = Th.acc, checkedThumbColor = Th.onAcc))
}

@Composable
private fun Field(label: String, value: String, secret: Boolean = false, set: (String) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(label, style = body(17, Th.mut))
    BasicTextField(
        value, set, singleLine = true, textStyle = body(24, Th.fg), cursorBrush = SolidColor(Th.acc),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Th.surf).padding(14.dp),
    )
}
