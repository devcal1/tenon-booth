package au.tenon.owner

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/* The portal's own words and rules (apps/api/portal/app.js), so phone and portal always agree. */

enum class St { Bad, Off, Warn, Ok } // most urgent first

const val LOW = 20 // prints left; same mark as the portal and print agent
const val LOW_BATTERY = 30

private val PROBLEMS = mapOf(
    "out_of_paper" to "Out of paper", "out_of_ribbon" to "Out of ribbon", "wrong_media" to "Wrong paper loaded",
    "ribbon_error" to "Ribbon problem, reload the ribbon", "cover_open" to "Printer door open", "no_scrap_box" to "Scrap box missing",
    "paper_jam" to "Paper jam", "hardware_fault" to "Printer fault, power cycle it", "offline" to "Not answering, check power and cable",
)
val MODES = mapOf("Normal" to "Normal", "DigitalOnlyToday" to "Digital only today", "BackSoon" to "Back soon")
val PRODUCTS = mapOf("TwinCards" to "Twin Cards", "Postcard" to "Postcard", "DigitalOnly" to "Digital only")

fun problemText(p: String?) = when {
    p == null -> ""
    p.startsWith("print agent") -> "Print box not answering"
    else -> PROBLEMS[p] ?: p
}

data class Verdict(val st: St, val head: String, val say: String)

fun judge(b: Booth, now: Instant): Verdict {
    val problem = problemText(b.printerProblem)
    return when {
        b.lastSeenAt == null && b.liveKeys > 0 -> Verdict(St.Off, "Connected, not heard from yet", "Its first report should arrive within a minute.")
        b.lastSeenAt == null -> Verdict(St.Off, "Not connected yet", "Make a connection code and type it on the tablet.")
        b.liveKeys == 0 -> Verdict(St.Bad, "Cut off", "Its key no longer works. Make a connection code to bring it back.")
        !b.online -> Verdict(St.Off, "Offline", "Last seen ${ago(b.lastSeenAt, now)}. Check the tablet has power and Wi-Fi. The figures below are the last it sent.")
        b.printerState in setOf("needs_staff", "fault", "offline") -> Verdict(St.Bad,
            problem.ifEmpty { if (b.printerState == "offline") "Printer offline" else "Printer needs staff" }, "It is selling digital only until the printer is fixed.")
        b.mediaLeft != null && b.mediaLeft <= LOW -> Verdict(St.Warn, "Paper low", "${b.mediaLeft} prints left on the roll. Get a new roll there soon.")
        b.batteryPct != null && b.batteryPct < LOW_BATTERY -> Verdict(St.Warn, "Battery low", "Check the tablet is plugged in and charging.")
        else -> Verdict(St.Ok, "All good", "Nothing to do.")
    }
}

fun connection(b: Booth): Pair<St, String> = when {
    b.lastSeenAt == null -> St.Off to "Never seen"
    b.online -> St.Ok to "Online"
    else -> St.Off to "Offline"
}

fun printer(b: Booth): Pair<St, String> {
    val (st, text) = when (b.printerState) {
        null, "unknown" -> return St.Off to "Not known"
        "ready" -> St.Ok to "Ready"
        "busy" -> St.Ok to "Printing"
        "needs_staff" -> St.Bad to "Needs staff"
        "fault" -> St.Bad to "Fault"
        "offline" -> St.Bad to "Offline"
        else -> St.Off to b.printerState
    }
    return (if (b.online) st else St.Off) to text
}

fun paperState(b: Booth) = when {
    b.mediaLeft == null || !b.online -> St.Off
    b.mediaLeft <= 0 -> St.Bad
    b.mediaLeft <= LOW -> St.Warn
    else -> St.Ok
}

fun sorted(booths: List<Booth>, now: Instant) = booths.sortedWith(compareBy({ judge(it, now).st }, { it.name }))

fun backupWords(b: BackupStatus, now: Instant): Verdict = when (b.state) {
    "waiting" -> Verdict(St.Off, "Waiting for the first backup", "It starts within 10 minutes of set-up.")
    "running" -> Verdict(St.Ok, "Backing up now", "This can take a few minutes.")
    "ok" -> if (b.error != null) Verdict(St.Warn, "Last try failed",
        "${if (b.refused == true) "" else "It tries again every hour. "}The NAS still has the copy from ${ago(b.lastSuccess!!, now)}.")
    else Verdict(St.Ok, "Backed up", "Encrypted, and checked on the NAS.")
    "late" -> Verdict(St.Bad, "No backup on the NAS for two days", b.lastSuccess?.let { "The last good copy is from ${stamp(it)}." } ?: "No copy has reached it yet.")
    else -> Verdict(St.Warn, "Not set up", "Everything is on this one server. If it is lost, so are your sales records and guest photos.")
}

fun promoGives(p: Promo) = when (p.kind) { "free" -> "Free session"; "percent" -> "${p.value}% off"; else -> "${money(p.value)} off" }

// ---- money and time

fun money(cents: Int) = "$" + plainMoney(cents)
fun plainMoney(cents: Int) = String.format(Locale.ROOT, "%d.%02d", cents / 100, cents % 100)

/** "5", "5.5" or "$5.50" → cents; null if it isn't a price. */
fun cents(typed: String): Int? {
    val t = typed.trim().removePrefix("$")
    if (!Regex("""\d{1,4}(\.\d{0,2})?""").matches(t)) return null
    return t.toBigDecimal().movePointRight(2).intValueExact()
}

fun instant(iso: String): Instant = OffsetDateTime.parse(iso).toInstant()

fun ago(iso: String, now: Instant): String {
    val s = Duration.between(instant(iso), now).seconds.coerceAtLeast(0)
    val m = s / 60; val h = m / 60
    return when {
        s < 60 -> "$s s ago"
        m < 60 -> "$m min ago"
        h < 48 -> "$h h ${m % 60} min ago"
        else -> "${h / 24} days ago"
    }
}

private val EN = Locale.forLanguageTag("en-AU")
private fun format(iso: String, pattern: String, zone: String?) =
    DateTimeFormatter.ofPattern(pattern, EN).format(instant(iso).atZone(zone?.let(ZoneId::of) ?: ZoneId.systemDefault())).replace(" AM", " am").replace(" PM", " pm")

/** "Tue 15 Dec, 2:45 am", in [zone] or the phone's own. */
fun stamp(iso: String, zone: String? = null) = format(iso, "EEE d MMM, h:mm a", zone)
fun clock(iso: String, zone: String? = null) = format(iso, "h:mm a", zone)
fun date(iso: String, zone: String? = null) = format(iso, "d MMM yyyy", zone)
fun dayOf(iso: String): LocalDate = instant(iso).atZone(ZoneId.systemDefault()).toLocalDate()

fun dayTitle(d: LocalDate, today: LocalDate): String {
    val text = DateTimeFormatter.ofPattern("EEE d MMM", EN).format(d)
    return when (d) { today -> "Today · $text"; today.minusDays(1) -> "Yesterday · $text"; else -> text }
}

fun count(n: Int, word: String) = "$n $word${if (n == 1) "" else "s"}"

/** "7k2q x9m4" → "7K2QX9M4", with the letters the server treats as digits. */
fun tidyCode(typed: String) = typed.uppercase().replace('O', '0').replace('I', '1').replace('L', '1').filter { it.isLetterOrDigit() }.take(8)
