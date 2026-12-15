package au.tenon.owner.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import au.tenon.owner.*
import java.time.LocalDate
import java.time.ZoneId

/* The portal's "Session roll" (review/stage4-photos/index.html) at phone width. View only. */

enum class Range(val label: String, val days: Long?) { Today("Today", 1), Week("Last 7 days", 7), All("Everything", null) }

/** Start of the first day to show, for the server's `since`. */
fun Range.since(): String? = days?.let { LocalDate.now().minusDays(it - 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toString() }

// Same eight as the portal: a booth's place in the order booths were added picks its colour for life.
private val BOOTH_COLOURS = listOf(0xFF1F6FD1, 0xFF94308F, 0xFF5FD0C5, 0xFF27306F, 0xFFB7A3FB, 0xFF0A7C99, 0xFF7CC8F2, 0xFF6D3FD4).map(::Color)
private val DARK_TEXT = setOf(2, 4, 6)
private fun colourOf(b: Booth) = BOOTH_COLOURS[(b.seq - 1).coerceAtLeast(0) % 8]

private fun boothOf(x: Shoot, s: UiState) = x.booth ?: s.booths.find { it.id == x.boothId } ?: Booth(x.boothId, x.boothId)

fun kindName(x: Shoot, p: Photo) = when (p.kind) {
    "pose" -> "Pose ${p.pose}"
    "gif" -> "GIF"
    else -> if (x.product == "TwinCards") "Print card" else "Print"
}

@Composable private fun Badge(b: Booth) {
    val c = colourOf(b)
    val hollow = b.seq > 8
    val text = Regex("""^Booth (\d{1,3})\b""", RegexOption.IGNORE_CASE).find(b.name)?.groupValues?.get(1) ?: Regex("""^Sample (\d)""").find(b.name)?.let { "S" + it.groupValues[1] } ?: "${b.seq}"
    Box(
        Modifier.height(20.dp).widthIn(min = 20.dp).background(if (hollow) Color.White else c, RoundedCornerShape(6.dp))
            .then(if (hollow) Modifier.border(3.dp, c, RoundedCornerShape(6.dp)) else Modifier).padding(horizontal = 4.dp),
        Alignment.Center,
    ) { Text(text, color = if (hollow || (b.seq - 1) % 8 in DARK_TEXT) C.Ink else Color.White, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.ExtraBold) }
}

@Composable fun PhotosPage(
    admin: Admin, s: UiState, roll: PhotoRoll?, range: Range, banner: @Composable () -> Unit, pick: (Range) -> Unit, open: (Shoot, Photo) -> Unit,
) = Scroll {
    val sessions = roll?.sessions.orEmpty()
    item { banner() }
    item { Heading("Photos", if (roll != null) "${count(sessions.size, "session")} · ${count(sessions.sumOf { it.photos.size }, "photo")}" else null) }
    item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Pick(Range.entries, range, { it.label }, pick) } }
    if (roll == null) {
        item { Small(if (s.trouble == null) "Loading…" else "Guest photos aren’t kept on this phone. They show here once the server answers.") }
        return@Scroll
    }
    if (sessions.isEmpty()) item {
        Panel {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
                Value(when (range) { Range.Today -> "No photos today"; Range.Week -> "No photos in the last 7 days"; Range.All -> "No photos on the server" })
                Small("Photos show here as each booth uploads them, and delete themselves when the venue’s keep-for days are up.")
            }
        }
    }
    val today = LocalDate.now()
    sessions.groupBy { dayOf(it.at) }.forEach { (day, list) ->
        item("day $day") { Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) { Value(dayTitle(day, today)); Small(count(list.size, "session")) } }
        list.forEach { x -> item(x.id) { Panel { ShootRow(admin, x, s, open) } } }
    }
    if (roll.more) item { Small("Showing the newest ${sessions.size} sessions. Older ones are still kept.") }
    if (roll.samples.isNotEmpty()) {
        item { Column(Modifier.padding(top = 8.dp)) { Value("Sample shoots"); Small("Invented people, to show the layout.") } }
        roll.samples.forEach { x -> item("sample ${x.id}") { Panel { ShootRow(admin, x, s, open) } } }
    }
}

@Composable private fun ShootRow(admin: Admin, x: Shoot, s: UiState, open: (Shoot, Photo) -> Unit) {
    val b = boothOf(x, s)
    val stripe = colourOf(b)
    Column(Modifier.fillMaxWidth().drawBehind { drawRect(stripe, Offset.Zero, Size(4.dp.toPx(), size.height)) }.padding(14.dp, 10.dp, 10.dp, 10.dp), Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Value(clock(x.at))
            Badge(b)
            Text(b.name, Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        Small(listOfNotNull(PRODUCTS[x.product], x.eventName).joinToString(" · "))
        if (x.missing > 0) Mark(St.Off, "${x.arrived} of ${x.expected} uploaded", size = 13)
        val cells: List<Photo?> = x.photos + List(x.missing) { null }
        cells.chunked(3).forEach { line ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(5.dp)) {
                line.forEach { p ->
                    val cell = Modifier.weight(1f).aspectRatio(4f / 3).clip(RoundedCornerShape(4.dp))
                    if (p == null) Box(cell.background(Color(0xFFEFEDF4)), Alignment.Center) { Text("Not uploaded yet", color = C.Muted, fontSize = 11.sp, textAlign = TextAlign.Center) }
                    else Tile(admin, x, p, cell.clickable(role = Role.Button) { open(x, p) }.semantics { contentDescription = "${kindName(x, p)}, ${b.name}, ${stamp(x.at)}" })
                }
                repeat(3 - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** A photo, loaded when it comes on screen. Null bitmap with [tried] means it can't be shown. */
@Composable private fun rememberPhoto(admin: Admin, x: Shoot, p: Photo, size: String): Pair<Bitmap?, Boolean> {
    val state = produceState(admin.cachedPhoto(p.id, size) to false, p.id, size) {
        if (value.first == null) value = admin.photo(x.booth != null, p.id, size) to true
    }
    return state.value
}

@Composable private fun Tile(admin: Admin, x: Shoot, p: Photo, modifier: Modifier) {
    val (bmp, tried) = rememberPhoto(admin, x, p, "thumb")
    val tall = p.kind == "sheet" && x.product == "Postcard"
    Box(modifier.background(Color(0xFFE7E4EE)), Alignment.Center) {
        if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = if (tall) ContentScale.Fit else ContentScale.Crop)
        else if (tried) Text("Can’t be shown", color = C.Muted, fontSize = 11.sp)
    }
}

// ---------------------------------------------------------------- one photo, full screen

/** Swipes through every photo of the session it was opened from. */
@Composable fun PhotoViewer(admin: Admin, x: Shoot, start: Photo, s: UiState, close: () -> Unit) {
    BackHandler(onBack = close)
    val pager = rememberPagerState(x.photos.indexOf(start).coerceAtLeast(0)) { x.photos.size }
    val p = x.photos[pager.currentPage.coerceIn(x.photos.indices)]
    val b = boothOf(x, s)
    Column(Modifier.fillMaxSize()) {
        TopBar(kindName(x, p), "${pager.currentPage + 1} of ${x.photos.size}", close = true, onBack = close)
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth().background(C.Ink)) { i ->
            val q = x.photos[i]
            val (large, tried) = rememberPhoto(admin, x, q, "large")
            val shown = large ?: admin.cachedPhoto(q.id, "thumb").takeIf { !tried }
            Box(Modifier.fillMaxSize().padding(8.dp), Alignment.Center) {
                if (shown != null) Image(shown.asImageBitmap(), kindName(x, q), Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                else Text(if (tried) "This photo can’t be shown. It may have just been deleted." else "Loading…", Modifier.padding(32.dp), Color.White, textAlign = TextAlign.Center)
            }
        }
        Column(Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().padding(16.dp, 12.dp), Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Badge(b); Value(b.name) }
            Small(listOfNotNull(stamp(x.at), PRODUCTS[x.product], x.eventName, x.venueName).joinToString(" · "))
            if (x.booth != null) Small("Sample, not a real shoot") else p.deleteAfter?.let { Small("Deletes ${date(it)}") }
        }
    }
}
