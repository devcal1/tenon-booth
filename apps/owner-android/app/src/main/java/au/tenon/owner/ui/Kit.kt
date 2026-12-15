package au.tenon.owner.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import au.tenon.owner.R
import au.tenon.owner.St
import kotlinx.coroutines.launch

/* "Pocket Desk" (review/stage4a/index.html, direction 1): the portal's Control Desk at phone width. */

object C {
    val Page = Color(0xFFF6F5F9)
    val Ink = Color(0xFF15121F)
    val Muted = Color(0xFF5F5A6E)
    val Line = Color(0xFFE3E0EA)
    val Edge = Color(0xFFCFCBD9)
    val Lime = Color(0xFFC8F542)
    val LimeEdge = Color(0xFF9FC928)
    val Ok = Color(0xFF1B7A4B)
    val Warn = Color(0xFF8F5400)
    val Bad = Color(0xFFB3261E)
    val Track = Color(0xFFDDD9E6)
}

val St.colour get() = when (this) { St.Ok -> C.Ok; St.Warn -> C.Warn; St.Bad -> C.Bad; St.Off -> C.Muted }
private val St.glyph get() = when (this) { St.Ok -> "✓"; St.Warn -> "!"; St.Bad -> "✕"; St.Off -> "–" }

@Composable fun ScoochTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = lightColorScheme(
        primary = C.Ink, onPrimary = Color.White, primaryContainer = C.Lime, onPrimaryContainer = C.Ink,
        secondaryContainer = C.Lime, onSecondaryContainer = C.Ink, background = C.Page, onBackground = C.Ink,
        surface = C.Page, onSurface = C.Ink, onSurfaceVariant = C.Muted, outline = Color(0xFF8D86A0), outlineVariant = C.Line, error = C.Bad,
        surfaceContainerLow = Color.White, surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFF1EEF7),
    ),
) { Surface(color = C.Page, contentColor = C.Ink, content = content) }

@Composable fun Wordmark(height: Dp = 24.dp) = Row(
    Modifier.clearAndSetSemantics { contentDescription = "Scooch" }, Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
) {
    Image(painterResource(R.drawable.mark), null, Modifier.height(height))
    Text("SCOOCH", fontWeight = FontWeight.Black, fontSize = (height.value * .75f).sp, letterSpacing = (-.04).em)
}

@Composable fun Small(text: String, modifier: Modifier = Modifier, colour: Color = C.Muted) = Text(text, modifier, colour, 13.sp, lineHeight = 18.sp)
@Composable fun Body(text: String, modifier: Modifier = Modifier) = Text(text, modifier, fontSize = 15.sp, lineHeight = 22.sp)
@Composable fun Value(text: String) = Text(text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)

/** Status: always a symbol and a word, never colour alone. [live] false greys it, keeping the symbol. */
@Composable fun Mark(st: St, text: String, live: Boolean = true, size: Int = 14, modifier: Modifier = Modifier) {
    val c = if (live) st.colour else C.Muted
    Row(modifier, Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
        Box(Modifier.size((size + 3).dp).background(c, CircleShape), Alignment.Center) {
            Text(st.glyph, Modifier.clearAndSetSemantics {}, Color.White, (size - 4).sp, lineHeight = (size - 3).sp, fontWeight = FontWeight.ExtraBold)
        }
        Text(text, color = c, fontSize = size.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable fun Rule() = HorizontalDivider(color = C.Line)

@Composable fun Panel(title: String? = null, side: String? = null, action: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(12.dp), Color.White, C.Ink, border = BorderStroke(1.dp, C.Line)) {
        Column {
            if (title != null) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = 14.dp, end = if (action != null) 6.dp else 14.dp),
                    Arrangement.SpaceBetween, Alignment.CenterVertically,
                ) {
                    Text(title.uppercase(), Modifier.semantics { heading() }, C.Muted, 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = .06.em)
                    if (action != null) action() else if (side != null) Small(side)
                }
                Rule()
            }
            content()
        }
    }
}

enum class Kind { Plain, Main, Danger }

@Composable fun Btn(text: String, modifier: Modifier = Modifier, kind: Kind = Kind.Plain, enabled: Boolean = true, busy: Boolean = false, onClick: () -> Unit) {
    val (bg, fg, edge) = when (kind) {
        Kind.Main -> Triple(C.Lime, C.Ink, C.LimeEdge)
        Kind.Danger -> Triple(C.Bad, Color.White, C.Bad)
        Kind.Plain -> Triple(Color.White, C.Ink, C.Edge)
    }
    OutlinedButton(
        onClick, modifier.heightIn(min = 48.dp), enabled && !busy, RoundedCornerShape(10.dp),
        ButtonDefaults.outlinedButtonColors(bg, fg, if (kind == Kind.Plain) Color.White else C.Line, C.Muted),
        border = BorderStroke(1.dp, if (enabled) edge else C.Line), contentPadding = PaddingValues(horizontal = 16.dp),
    ) { Text(if (busy) "One moment…" else text, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1) }
}

/** Main button of a form: busy while it runs, then closes or shows what went wrong. */
@Composable fun Save(text: String, enabled: Boolean, done: () -> Unit, kind: Kind = Kind.Main, run: suspend () -> String?) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    ErrorLine(error)
    Btn(text, Modifier.fillMaxWidth(), kind, enabled, busy) {
        scope.launch {
            busy = true
            error = null
            error = run()
            busy = false
            if (error == null) done()
        }
    }
}

/** A quiet button for a panel's heading. */
@Composable fun HeadBtn(text: String, enabled: Boolean, onClick: () -> Unit) =
    TextButton(onClick, Modifier.heightIn(min = 48.dp), enabled, colors = ButtonDefaults.textButtonColors(contentColor = C.Ink), contentPadding = PaddingValues(horizontal = 10.dp)) {
        Text("+ $text", fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }

@Composable fun ErrorLine(text: String?) {
    if (text != null) Text(text, color = C.Bad, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp)
}

/** A row that opens something. */
@Composable fun Go(title: String, hint: String, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled, role = Role.Button, onClick = onClick).padding(14.dp, 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (!enabled) C.Muted else if (danger) C.Bad else C.Ink, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Small(hint)
        }
        if (!danger) Text("›", Modifier.clearAndSetSemantics {}, C.Muted, 24.sp)
    }
}

@Composable fun Banner(st: St, head: String, say: String, button: String? = null, busy: Boolean = false, onClick: () -> Unit = {}) {
    val (bg, edge) = when (st) {
        St.Bad -> Color(0xFFFDF0EF) to Color(0xFFEEC3BF)
        St.Warn -> Color(0xFFFFF6E5) to Color(0xFFECD29B)
        St.Off -> Color(0xFFF1EFF5) to Color(0xFFD6D2E0)
        St.Ok -> Color(0xFFEEF8F2) to Color(0xFFBFE0CD)
    }
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(10.dp), bg, C.Ink, border = BorderStroke(1.dp, edge)) {
        Row(Modifier.padding(14.dp, 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Mark(st, head, size = 15)
                Text(say, fontSize = 14.sp, lineHeight = 20.sp)
            }
            if (button != null) Btn(button, busy = busy, onClick = onClick)
        }
    }
}

@Composable fun PaperBar(st: St, left: Int, total: Int?, live: Boolean, width: Dp = 30.dp) {
    if (total == null || total <= 0) return
    Box(Modifier.size(width, 6.dp).clip(CircleShape).background(C.Track)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth((left.toFloat() / total).coerceIn(0f, 1f)).background(if (live) st.colour else C.Muted))
    }
}

@Composable fun Field(
    label: String, value: String, modifier: Modifier = Modifier, hint: String? = null, keyboard: KeyboardOptions = KeyboardOptions.Default,
    prefix: String? = null, style: TextStyle = LocalTextStyle.current, enabled: Boolean = true, onChange: (String) -> Unit,
) = Column(modifier) {
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(), enabled, textStyle = style, label = { Text(label, maxLines = 1) },
        prefix = prefix?.let { p -> { Text(p) } }, keyboardOptions = keyboard, singleLine = true, shape = RoundedCornerShape(10.dp),
        colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = Color.White, focusedContainerColor = Color.White, disabledContainerColor = Color.White),
    )
    if (hint != null) Small(hint, Modifier.padding(4.dp, 3.dp))
}

/** One of several, as chips; the caller supplies the row. */
@Composable fun <T> Pick(options: List<T>, chosen: T, label: (T) -> String, onPick: (T) -> Unit) = options.forEach { o ->
    val on = o == chosen
    FilterChip(
        on, { onPick(o) }, { Text(label(o), fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }, shape = RoundedCornerShape(8.dp),
        colors = FilterChipDefaults.filterChipColors(containerColor = Color.White, labelColor = C.Ink, selectedContainerColor = C.Ink, selectedLabelColor = Color.White),
        border = BorderStroke(1.dp, if (on) C.Ink else C.Edge),
    )
}

@Composable fun TopBar(title: String?, sub: String? = null, side: String? = null, close: Boolean = false, onBack: (() -> Unit)? = null) {
    Surface(color = Color.White, contentColor = C.Ink) {
        Column(Modifier.statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = if (onBack == null) 16.dp else 4.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) {
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack).semantics { contentDescription = if (close) "Close" else "Back" },
                        Alignment.Center,
                    ) { Text(if (close) "✕" else "‹", Modifier.clearAndSetSemantics {}, fontSize = if (close) 18.sp else 30.sp) }
                }
                Box(Modifier.weight(1f)) {
                    if (title == null) Wordmark() else Column {
                        Text(title, Modifier.semantics { heading() }, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (sub != null) Text(sub, color = C.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (side != null) Small(side)
            }
            Rule()
        }
    }
}

@Composable fun Heading(text: String, sub: String? = null) = Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(10.dp), Alignment.Bottom) {
    Text(text, Modifier.semantics { heading() }, fontWeight = FontWeight.Bold, fontSize = 21.sp)
    if (sub != null) Small(sub, Modifier.padding(bottom = 3.dp))
}

/** A small form screen: scrolls, and keeps clear of the keyboard. */
@Composable fun Form(title: String, onBack: () -> Unit, sub: String? = null, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize().imePadding()) {
    TopBar(title, sub, onBack = onBack)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item { Column(Modifier.navigationBarsPadding(), Arrangement.spacedBy(14.dp), content = content) }
    }
}

/** The body of a tab: one scrolling column of panels. */
@Composable fun Scroll(content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) =
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
