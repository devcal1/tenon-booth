package au.tenon.owner.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import au.tenon.owner.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

const val POLL_MS = 15_000L // same as the portal

enum class Tab(val label: String, path: String) {
    Booths("Booths", "M5,20V12a7,7 0 0 1 14,0v8z"),
    Venues("Venues", "M12,21s-7,-6.1 -7,-11a7,7 0 0 1 14,0c0,4.900 -7,11 -7,11zM12,7.500a2.500,2.500 0 1 0 0.010,0z"),
    Photos("Photos", "M4,5h16v14H4zM4,16l4.500,-4.500 3.500,3.500 3,-3 5,5M15.500,8.200a0.800,0.800 0 1 0 0.010,0z"),
    Server("Server", "M4,5h16v6H4zM4,13h16v6H4zM7.500,8h0.010M7.500,16h0.010");

    val icon: ImageVector = ImageVector.Builder(label, 24.dp, 24.dp, 24f, 24f)
        .addPath(PathParser().parsePathString(path).toNodes(), stroke = SolidColor(C.Ink), strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()
}

@Composable fun Locked(ask: () -> Unit) = Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.spacedBy(24.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    Wordmark(40.dp)
    Btn("Unlock", kind = Kind.Main, onClick = ask)
}

@Composable fun App(admin: Admin, canLock: Boolean) {
    val s by admin.state.collectAsStateWithLifecycle()
    if (s.link == null) SignIn(admin) else Desk(admin, s, canLock)
}

// ---------------------------------------------------------------- sign-in, in two steps

@Composable fun SignIn(admin: Admin, foundAt: String? = null) {
    var address by rememberSaveable { mutableStateOf(admin.lastUrl) }
    var server by rememberSaveable { mutableStateOf(foundAt) }
    var code by remember { mutableStateOf("") }
    val found = server
    BackHandler(found != null) { server = null }
    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(20.dp), Arrangement.spacedBy(14.dp)) {
        Spacer(Modifier.height(28.dp))
        Wordmark(36.dp)
        Spacer(Modifier.height(8.dp))
        Heading("Sign in this phone", "Step ${if (found == null) 1 else 2} of 2")
        if (found == null) {
            Body("Where is your Scooch server? The admin page shows its address under Phones, when you add one.")
            Field("Server address", address, hint = "Use its Tailscale address (100.…) so the app works away from home too.",
                keyboard = KeyboardOptions(KeyboardCapitalization.None, false, KeyboardType.Uri)) { address = it }
            Save("Find it", address.isNotBlank(), {}) { attempt { server = admin.findServer(address) } }
        } else {
            Panel { Row(Modifier.padding(14.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Mark(St.Ok, "Found your Scooch server"); Small(found) }
                Btn("Change") { server = null }
            } }
            Body("On your computer, open the admin page, go to Phones and add this phone. Then type its one-time code here.")
            Field("One-time code", code, style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 24.sp, letterSpacing = .12.em, textAlign = TextAlign.Center),
                hint = "8 letters and numbers. Leave out the dash.", keyboard = KeyboardOptions(KeyboardCapitalization.Characters, false, KeyboardType.Ascii)) { code = tidyCode(it) }
            Save("Sign in", code.length == 8, {}) { attempt { admin.signIn(found, code, "${Build.MANUFACTURER} ${Build.MODEL}".replaceFirstChar(Char::uppercase), Build.VERSION.RELEASE) } }
        }
    }
}

private suspend fun attempt(block: suspend () -> Unit): String? = try { block(); null } catch (e: Exception) {
    if (e is CancellationException) throw e
    if (e.unreachable()) "Can’t reach the server. Check this phone is on your home Wi-Fi or Tailscale." else e.message
}

// ---------------------------------------------------------------- the four tabs

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun Desk(admin: Admin, s: UiState, canLock: Boolean, startTab: Tab = Tab.Booths, startBooth: String? = null) {
    var tab by rememberSaveable { mutableStateOf(startTab) }
    var boothId by rememberSaveable { mutableStateOf(startBooth) }
    var task by rememberSaveable { mutableStateOf<BoothTask?>(null) }
    var venueId by rememberSaveable { mutableStateOf<String?>(null) }
    var venueTask by remember { mutableStateOf<VenueTask?>(null) }
    var detail by remember { mutableStateOf<Pair<String, VenueDetail>?>(null) }
    var range by rememberSaveable { mutableStateOf(Range.Week) }
    var roll by remember { mutableStateOf<PhotoRoll?>(null) }
    var viewing by remember { mutableStateOf<Pair<Shoot, Photo>?>(null) }
    var portal by rememberSaveable { mutableStateOf(false) }
    var signingOut by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    // Fresh every 15 s while the app is on screen, and ages ("20 s ago") move along with it.
    var now by remember { mutableStateOf(s.now()) }
    LaunchedEffect(s.link) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { admin.refresh(); delay(POLL_MS) } } }
    LaunchedEffect(s.skew) { while (true) { now = s.now(); delay(1_000) } }

    val venue = s.venues.find { it.id == venueId } ?: s.venues.firstOrNull()
    LaunchedEffect(tab, venue, s.live, venueTask) { if (tab == Tab.Venues && venue != null && s.live) loadVenue(admin, venue)?.let { detail = venue.id to it } }
    LaunchedEffect(tab, range, s.live) {
        while (tab == Tab.Photos && s.live) { admin.load { photos(range.since()) }?.let { roll = it }; delay(60_000) }
    }

    // With one booth there is no list to pick from: open straight on it.
    val only = s.booths.singleOrNull()
    val booth = only ?: s.booths.find { it.id == boothId }

    if (portal) { AdminPage(admin, s.link!!.url) { portal = false; scope.launch { admin.refresh() } }; return }
    viewing?.let { (x, p) -> PhotoViewer(admin, x, p, s) { viewing = null }; return }
    if (tab == Tab.Booths && booth != null && task != null && task != BoothTask.CutOff) {
        val done = { task = null }
        BackHandler(onBack = done)
        when (task) { BoothTask.Code -> CodePage(admin, booth, s, done); BoothTask.Rename -> RenamePage(admin, booth, s, done); else -> PinPage(admin, booth, s, done) }
        return
    }
    if (tab == Tab.Venues && venue != null && (venueTask == VenueTask.AddEvent || venueTask == VenueTask.AddPromo)) {
        val done = { venueTask = null }
        BackHandler(onBack = done)
        if (venueTask == VenueTask.AddEvent) AddEventPage(admin, venue, s, done) else AddPromoPage(admin, venue, s, done)
        return
    }

    val onBooth = tab == Tab.Booths && booth != null && only == null
    BackHandler(onBooth || tab != Tab.Booths) { if (onBooth) boothId = null else tab = Tab.Booths }

    val banner: @Composable () -> Unit = {
        val last = s.seen?.status?.time?.let { "What you see is from ${stamp(it)}, ${ago(it, now)}." }.orEmpty()
        when (s.trouble) {
            Trouble.Unreachable -> Banner(St.Warn, "Can’t reach the server", "${s.troubleText} $last".trim(), "Try again", s.checking) { scope.launch { admin.refresh() } }
            Trouble.SignedOut -> Banner(St.Bad, "This phone has been cut off", s.troubleText, "Sign in again") { admin.forget() }
            Trouble.Other -> Banner(St.Warn, "That didn’t load", s.troubleText, "Try again", s.checking) { scope.launch { admin.refresh() } }
            null -> {}
        }
    }
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(s.toast) { s.toast?.let { admin.toastShown(); launch { snack.showSnackbar(it) } } }

    Scaffold(
        containerColor = C.Page,
        topBar = {
            val side = if (s.live) null else s.seen?.status?.time?.let { "Last update ${clock(it)}" }
            if (tab == Tab.Booths && booth != null) TopBar(booth.name, booth.id, side, onBack = if (only == null) ({ boothId = null }) else null) else TopBar(null, side = side)
        },
        snackbarHost = { SnackbarHost(snack) { Snackbar(it, containerColor = C.Ink, contentColor = Color.White) } },
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        tab == t, { if (tab == t) boothId = null; tab = t; task = null; venueTask = null },
                        { Icon(t.icon, null) }, label = { Text(t.label, fontWeight = FontWeight.SemiBold) },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = C.Lime, selectedIconColor = C.Ink, unselectedIconColor = C.Muted, selectedTextColor = C.Ink, unselectedTextColor = C.Muted),
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).consumeWindowInsets(pad).imePadding()) {
            when {
                s.seen == null -> Scroll { item { banner() }; if (s.trouble == null) item { Small("Loading…") } }
                tab == Tab.Booths -> if (booth != null) BoothPage(booth, s, now, banner) { task = it } else BoothList(s, now, banner) { boothId = it }
                tab == Tab.Venues -> VenuesPage(admin, s, venue, detail?.takeIf { it.first == venue?.id }?.second, banner, { venueId = it.id }) { venueTask = it }
                tab == Tab.Photos -> PhotosPage(admin, s, roll, range, banner, { range = it; roll = null }) { x, p -> viewing = x to p }
                else -> ServerPage(admin, s, now, canLock, banner, { portal = true }) { signingOut = true }
            }
        }
    }

    @Composable fun Sheet(close: () -> Unit, content: @Composable () -> Unit) =
        ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Color.White) { content() }
    if (task == BoothTask.CutOff && booth != null) Sheet({ task = null }) { CutOff(admin, booth) { task = null } }
    if (signingOut) Sheet({ signingOut = false }) { SignOut(admin) { signingOut = false } }
    when (val t = venueTask) {
        is VenueTask.EndEvent -> Sheet({ venueTask = null }) {
            Ask(if (t.running) "End ${t.e.name} now?" else "Remove ${t.e.name}?",
                listOf(if (t.running) "Booths at this venue go back to normal prices at their next sync." else "It hasn’t started, so nothing else is lost."),
                if (t.running) "End now" else "Remove", "Keep it", { venueTask = null }) { admin.change(if (t.running) "Event ended." else "Event removed.") { endEvent(t.e.id) } }
        }
        is VenueTask.RemovePromo -> Sheet({ venueTask = null }) {
            Ask("Remove ${t.p.code}?", listOf("Nobody has used it yet."), "Remove", "Keep it", { venueTask = null }) { admin.change("Code removed.") { removePromo(t.p.id) } }
        }
        else -> {}
    }
}

@Composable private fun SignOut(admin: Admin, done: () -> Unit) = Ask(
    "Sign this phone out?", listOf("Its key stops working.", "To sign in again, you need a new code from the admin page."), "Sign out", "Stay signed in", done,
) { admin.signOut() }

// ---------------------------------------------------------------- server tab

@Composable fun ServerPage(admin: Admin, s: UiState, now: java.time.Instant, canLock: Boolean, banner: @Composable () -> Unit, openPortal: () -> Unit, signOut: () -> Unit) = Scroll {
    val status = s.seen!!.status
    val b = status.backup
    val words = backupWords(b, now)
    item { banner() }
    item { Heading("Server", if (s.live) "Server OK · ${status.version}" else "Version ${status.version}") }
    item {
        Panel("Backups", "Every night at 2:45 am") {
            Column(Modifier.padding(14.dp), Arrangement.spacedBy(10.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { Mark(words.st, words.head, s.live, 15); Small(words.say) }
                b.error?.let { Small(it) }
                if (b.lastSuccess != null) Text("On the NAS: ${stamp(b.lastSuccess)}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                if (b.state != "off") Save("Back up now", s.live && b.state != "running", {}) { admin.change("Backup started.") { backUpNow() } }
            }
        }
    }
    item { Panel("Admin page") { Go("Open the full admin page", "Venue details, add a booth or venue, everything else. Opens inside the app.", s.live, onClick = openPortal) } }
    item {
        Panel("This phone") {
            var lock by remember { mutableStateOf(admin.lock) }
            Row(Modifier.fillMaxWidth().padding(14.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("App lock", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Small(if (canLock) "Asks for your fingerprint or phone PIN" else "Set a screen lock on this phone to use it")
                }
                Switch(lock && canLock, { lock = it; admin.lock = it }, enabled = canLock, colors = SwitchDefaults.colors(checkedTrackColor = C.Ok))
            }
            Rule()
            Go("Sign this phone out…", "Signed in to ${s.link?.url.orEmpty()}", onClick = signOut)
        }
    }
    item { Small("Scooch Admin ${BuildConfig.VERSION_NAME}", Modifier.padding(horizontal = 4.dp)) }
}
