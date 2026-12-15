package au.tenon.owner.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import au.tenon.owner.*
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** What one venue's page shows beyond the venue itself. */
data class VenueDetail(val prices: Prices, val events: List<BoothEvent>, val promos: List<Promo>)

sealed interface VenueTask {
    data object AddEvent : VenueTask
    data object AddPromo : VenueTask
    data class EndEvent(val e: BoothEvent, val running: Boolean) : VenueTask
    data class RemovePromo(val p: Promo) : VenueTask
}

suspend fun loadVenue(admin: Admin, v: Venue): VenueDetail? = admin.load { VenueDetail(v.prices ?: standardPrices(), events(v.id), promos()) }

@Composable fun VenuesPage(
    admin: Admin, s: UiState, v: Venue?, detail: VenueDetail?, banner: @Composable () -> Unit, pick: (Venue) -> Unit, open: (VenueTask) -> Unit,
) = Scroll {
    item { banner() }
    item { Heading("Venues and prices", count(s.venues.size, "venue")) }
    if (v == null) { item { Panel { Small("No venues yet. Add one in the full admin page, on the Server tab.", Modifier.padding(14.dp)) } }; return@Scroll }
    item { Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { Pick(s.venues, v, { it.name }, pick) } }
    if (detail == null) { item { Small(if (s.trouble == null) "Loading…" else "Prices, events and codes show here once the server answers.") }; return@Scroll }
    item(v.id) { PricesPanel(admin, s, v, detail.prices) }
    item {
        Panel("Events", action = { HeadBtn("Add an event", s.live) { open(VenueTask.AddEvent) } }) {
            val now = s.now()
            val shown = detail.events.filter { instant(it.endsAt) > now }.sortedBy { it.startsAt }
            if (shown.isEmpty()) Small("Nothing on now or coming up here.", Modifier.padding(14.dp))
            shown.forEachIndexed { i, e ->
                val running = instant(e.startsAt) <= now
                if (i > 0) Rule()
                Line(e.name, "${stamp(e.startsAt, v.timezone)} to ${if (date(e.startsAt, v.timezone) == date(e.endsAt, v.timezone)) clock(e.endsAt, v.timezone) else stamp(e.endsAt, v.timezone)}", if (e.free) "Free · host pays" else "Guests pay") {
                    Btn(if (running) "End now" else "Remove", enabled = s.live) { open(VenueTask.EndEvent(e, running)) }
                }
            }
        }
    }
    item {
        Panel("Promo codes", action = { HeadBtn("Add a code", s.live) { open(VenueTask.AddPromo) } }) {
            val shown = detail.promos.filter { it.venueId == null || it.venueId == v.id }
            if (shown.isEmpty()) Small("No codes yet.", Modifier.padding(14.dp))
            shown.forEachIndexed { i, p ->
                if (i > 0) Rule()
                val used = "used ${p.uses}${p.maxUses?.let { " of $it" } ?: ""}"
                Line("${p.code} · ${promoGives(p)}", "${if (p.venueId == null) "All venues" else v.name} · $used · ${p.expiresAt?.let { "expires ${date(it, v.timezone)}" } ?: "never expires"}") {
                    if (p.uses == 0) Btn("Remove", enabled = s.live) { open(VenueTask.RemovePromo(p)) }
                }
            }
            Rule()
            Small("Booths can’t take codes yet. That comes with payments (Stage 5).", Modifier.padding(14.dp, 10.dp))
        }
    }
}

@Composable private fun Line(title: String, sub: String, tag: String? = null, action: @Composable () -> Unit) =
    Row(Modifier.fillMaxWidth().padding(14.dp, 8.dp, 8.dp, 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Small(sub)
            if (tag != null) Small(tag, colour = C.Ink)
        }
        action()
    }

@Composable private fun PricesPanel(admin: Admin, s: UiState, v: Venue, p: Prices) = Panel("Prices", if (v.prices != null) "AUD" else "AUD · standard prices") {
    val typed = remember(p) { mutableStateListOf(p.twinCards, p.postcard, p.digitalOnly, p.extraCopy).let { l -> mutableStateListOf(*l.map(::plainMoney).toTypedArray()) } }
    val labels = listOf("Twin Cards", "Postcard", "Digital only", "Extra copy")
    val values = typed.map(::cents)
    Column(Modifier.padding(14.dp, 10.dp, 14.dp, 14.dp), Arrangement.spacedBy(10.dp)) {
        listOf(0, 1, 2, 3).chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { i ->
                    Field(labels[i], typed[i], Modifier.weight(1f), prefix = "$ ", enabled = s.live, keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal)) { typed[i] = it.take(8) }
                }
            }
        }
        if (values.any { it == null }) ErrorLine("Type prices like 5.00.")
        val changed = values != listOf(p.twinCards, p.postcard, p.digitalOnly, p.extraCopy)
        Save("Save prices", s.live && changed && values.none { it == null }, {}) {
            admin.change("Prices saved. Booths pick them up at their next sync.") {
                setPrices(v.id, Prices(values[0]!!, values[1]!!, values[2]!!, values[3]!!, p.maxExtraCopies))
            }
        }
    }
}

// ---------------------------------------------------------------- adding events and codes

@Composable fun AddEventPage(admin: Admin, v: Venue, s: UiState, done: () -> Unit) = Form("Add an event", done, v.name) {
    var name by remember { mutableStateOf("") }
    var from by remember { mutableStateOf(LocalDateTime.of(LocalDate.now().plusDays(1), LocalTime.of(18, 0))) }
    var to by remember { mutableStateOf(from.plusHours(4)) }
    var free by remember { mutableStateOf(false) }
    val zone = ZoneId.of(v.timezone)
    val iso = { t: LocalDateTime -> t.atZone(zone).toInstant().toString() }
    Field("Event name", name, keyboard = KeyboardOptions(KeyboardCapitalization.Words)) { name = it.take(80) }
    WhenField("Starts", from, iso(from), v.timezone) { to = it.plus(java.time.Duration.between(from, to)); from = it }
    WhenField("Ends", to, iso(to), v.timezone) { to = it }
    Small("Times are in ${v.name}’s time zone (${v.timezone.substringAfter('/').replace('_', ' ')}).")
    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(free, { free = it }); Text("Free for guests (the host pays)", fontSize = 15.sp) }
    if (to <= from) ErrorLine("The event has to end after it starts.")
    Save("Add event", name.isNotBlank() && to > from && s.live, done) { admin.change("Event added.") { addEvent(v.id, name.trim(), iso(from), iso(to), free) } }
}

/** Shows a date and time; tapping asks for the date, then the time, with the phone's own pickers. */
@Composable private fun WhenField(label: String, value: LocalDateTime, iso: String, zone: String, onPick: (LocalDateTime) -> Unit) {
    val context = LocalContext.current
    Panel {
        Go("$label: ${stamp(iso, zone)}", "Tap to change") {
            DatePickerDialog(context, { _, y, m, d ->
                TimePickerDialog(context, { _, h, min -> onPick(LocalDateTime.of(y, m + 1, d, h, min)) }, value.hour, value.minute, DateFormat.is24HourFormat(context)).show()
            }, value.year, value.monthValue - 1, value.dayOfMonth).show()
        }
    }
}

@Composable fun AddPromoPage(admin: Admin, v: Venue, s: UiState, done: () -> Unit) = Form("Add a promo code", done, v.name) {
    var code by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("free") }
    var amount by remember { mutableStateOf("") }
    var here by remember { mutableStateOf(true) }
    var most by remember { mutableStateOf("") }
    var lastDay by remember { mutableStateOf<LocalDate?>(null) }
    val context = LocalContext.current
    val zone = ZoneId.of(v.timezone)
    val ends: Instant? = lastDay?.atTime(23, 59)?.atZone(zone)?.toInstant()
    val value = when (kind) { "free" -> 0; "percent" -> amount.toIntOrNull()?.takeIf { it in 1..100 }; else -> cents(amount)?.takeIf { it > 0 } }

    Field("Code", code, hint = "Capital letters and numbers, 4 to 20 long.", style = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 18.sp),
        keyboard = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false)) { t -> code = t.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.take(20) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pick(listOf("free", "percent", "cents"), kind, { mapOf("free" to "Free session", "percent" to "Percent off", "cents" to "Dollars off")[it]!! }) { kind = it; amount = "" }
    }
    if (kind != "free") Field(if (kind == "percent") "Percent off" else "Dollars off", amount, keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal)) { amount = it.take(7) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Pick(listOf(true, false), here, { if (it) v.name else "All venues" }) { here = it } }
    Field("Most uses", most, hint = "Blank for no limit.", keyboard = KeyboardOptions(keyboardType = KeyboardType.Number)) { most = it.filter(Char::isDigit).take(6) }
    Panel {
        Go("Last day: ${ends?.let { date(it.toString(), v.timezone) } ?: "never expires"}", "Tap to change") {
            val d = lastDay ?: LocalDate.now().plusMonths(1)
            DatePickerDialog(context, { _, y, m, day -> lastDay = LocalDate.of(y, m + 1, day) }, d.year, d.monthValue - 1, d.dayOfMonth)
                .apply { setButton(DatePickerDialog.BUTTON_NEUTRAL, "Never expires") { _, _ -> lastDay = null } }.show()
        }
    }
    Save("Add code", code.length >= 4 && value != null && most != "0" && s.live, done) {
        admin.change("Code added.") { addPromo(if (here) v.id else null, code, kind, value!!, most.toIntOrNull(), ends?.toString()) }
    }
}
