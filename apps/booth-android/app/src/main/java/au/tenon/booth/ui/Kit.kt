package au.tenon.booth.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import au.tenon.booth.core.flow.Timer
import au.tenon.booth.core.template.Qr
import au.tenon.booth.print.Looks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/*
 * Building blocks for the Big Mirror screens (review/stage1/screens.html, direction C).
 * Screens are laid out on a fixed 1280x800 design canvas, the tablet's own resolution, so the
 * prototype's pixel positions carry straight over. 1.dp and 1.sp = one design pixel.
 */

/** Scooch house theme (venue themes come with the cloud, Stage 4/6). */
object Th {
    val bg = Color(0xFF15121F)
    val fg = Color.White
    val mut = Color(0xFFCFC8E6)
    val surf = Color(0x21FFFFFF)
    val acc = Color(0xFFC8F542)
    val accShadow = Color(0xFF8FB51F)
    val onAcc = Color(0xFF15121F)
    val brand = Color(0xFFFF3D7F)
    val sup = Color(0xFFB9A4FF)
    val warn = Color(0xFFFFB648)
    val ok = Color(0xFF49C98A)
    val bad = Color(0xFFFF7A6B)
}

const val W = 1280f
const val H = 800f

/** Scales the 1280x800 design to the screen, letterboxing if the aspect differs. */
@Composable
fun DesignCanvas(content: @Composable BoxScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        val outer = LocalDensity.current
        val wPx = with(outer) { maxWidth.toPx() }
        val hPx = with(outer) { maxHeight.toPx() }
        val scale = minOf(wPx / W, hPx / H)
        CompositionLocalProvider(LocalDensity provides Density(scale, 1f)) {
            Box(Modifier.requiredSize(W.dp, H.dp).background(Th.bg).clip(RoundedCornerShape(0.dp)), content = content)
        }
    }
}

/** Absolute placement in design pixels, like the prototype's P(left, top, width, height). */
fun Modifier.at(x: Number, y: Number, w: Number? = null, h: Number? = null): Modifier {
    var m = this.offset(x.toFloat().dp, y.toFloat().dp)
    if (w != null) m = m.width(w.toFloat().dp)
    if (h != null) m = m.height(h.toFloat().dp)
    return m
}

/** Taps that shouldn't show a ripple (whole-screen taps). */
fun Modifier.tap(onTap: () -> Unit) = clickable(interactionSource = MutableInteractionSource(), indication = null, onClick = onTap)

// ---- type ----

/** Headline: heavy, uppercase, tight (the prototype's Arial Black). Bundled display font to come. */
fun head(size: Number, color: Color = Th.fg) = TextStyle(
    fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Black, fontSize = size.toFloat().sp,
    letterSpacing = (-0.03).em, lineHeight = (size.toFloat() * 0.95f).sp, color = color,
)

fun body(size: Number, color: Color = Th.fg, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = FontFamily.SansSerif, fontWeight = weight, fontSize = size.toFloat().sp,
    lineHeight = (size.toFloat() * 1.3f).sp, color = color,
)

@Composable
fun Head(text: String, size: Number, modifier: Modifier = Modifier, color: Color = Th.fg, align: TextAlign = TextAlign.Start) =
    Text(text.uppercase(), modifier, style = head(size, color), textAlign = align)

@Composable
fun Lead(text: String, modifier: Modifier = Modifier, size: Number = 32, color: Color = Th.mut) =
    Text(text, modifier, style = body(size, color))

@Composable
fun Fine(text: String, modifier: Modifier = Modifier, size: Number = 22) =
    Text(text, modifier, style = body(size, Th.mut))

// ---- controls ----

/** The chunky lime call-to-action. [small] is the second line ("by itself in 45 s"). */
@Composable
fun Cta(
    text: String, modifier: Modifier = Modifier, small: String? = null, ghost: Boolean = false,
    size: Number = 40, onClick: () -> Unit,
) {
    val bg = if (ghost) Th.surf else Th.acc
    val fg = if (ghost) Th.fg else Th.onAcc
    Box(
        modifier
            .shadow(if (ghost) 0.dp else 10.dp, RoundedCornerShape(28.dp))
            .clip(RoundedCornerShape(28.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 34.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text.uppercase(), style = head(size, fg), textAlign = TextAlign.Center)
            if (small != null) Text(small, style = body(20, fg.copy(alpha = 0.75f), FontWeight.SemiBold))
        }
    }
}

/** Plain, sentence-case button for error screens (no caps, no slang). */
@Composable
fun PlainButton(text: String, modifier: Modifier = Modifier, ghost: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(24.dp)).background(if (ghost) Th.surf else Th.acc)
            .clickable(onClick = onClick).padding(horizontal = 34.dp, vertical = 22.dp),
    ) { Text(text, style = body(32, if (ghost) Th.fg else Th.onAcc, FontWeight.Bold)) }
}

/** Sticker label laid over the mirror. */
@Composable
fun Sticker(text: String, modifier: Modifier = Modifier, bg: Color = Th.brand, fg: Color = Color.White, size: Number = 40, angle: Float = 0f) {
    Box(
        modifier.rotate(angle).shadow(12.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp))
            .background(bg).padding(horizontal = 22.dp, vertical = 14.dp),
    ) { Text(text.uppercase(), style = head(size, fg)) }
}

@Composable
fun Chip(text: String, dot: Color = Th.ok, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(999.dp)).background(Th.surf).padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(dot))
        Text(text, style = body(20, Th.fg, FontWeight.SemiBold))
    }
}

/** Round icon button (review arrows, steppers). */
@Composable
fun Circle(label: String, modifier: Modifier = Modifier, size: Number = 104, onClick: () -> Unit) {
    Box(
        modifier.size(size.toFloat().dp).clip(CircleShape).background(Th.surf).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = head(size.toFloat() * 0.48f)) }
}

// ---- brand ----

@Composable
fun Mark(height: Number, modifier: Modifier = Modifier, knock: Color = Th.bg) {
    val h = height.toFloat()
    Canvas(modifier.size((h * 64 / 72).dp, h.dp)) {
        val s = size.height / 72f
        val arch = Path().apply {
            moveTo(6 * s, 70 * s); lineTo(6 * s, 32 * s)
            arcTo(androidx.compose.ui.geometry.Rect(6 * s, 6 * s, 58 * s, 58 * s), 180f, 180f, false)
            lineTo(58 * s, 70 * s); close()
        }
        drawPath(arch, Th.brand)
        drawCircle(knock, 11 * s, Offset(20 * s, 54 * s)); drawCircle(knock, 11 * s, Offset(44 * s, 54 * s))
        drawCircle(Th.acc, 11 * s, Offset(32 * s, 41 * s))
        drawCircle(Th.brand, 11 * s, Offset(32 * s, 41 * s), style = androidx.compose.ui.graphics.drawscope.Stroke(3.5f * s))
    }
}

/** Top bar: Scooch lockup on the left, a status chip on the right. */
@Composable
fun BoxScope.Bar(right: (@Composable () -> Unit)? = null) {
    Row(Modifier.at(56, 30), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Mark(56)
        Text("SCOOCH", style = head(44).copy(letterSpacing = (-0.05).em))
    }
    if (right != null) Box(Modifier.align(Alignment.TopEnd).padding(top = 36.dp, end = 56.dp)) { right() }
}

/** House background art: the pink arch, a lilac moon and lime dots, at [alpha]. */
@Composable
fun Art(alpha: Float) {
    Canvas(Modifier.fillMaxSize()) {
        val arch = Path().apply {
            moveTo(760f, 800f); lineTo(760f, 430f)
            arcTo(androidx.compose.ui.geometry.Rect(760f, 200f, 1220f, 660f), 180f, 180f, false)
            lineTo(1220f, 800f); close()
        }
        drawPath(arch, Th.brand, alpha = alpha)
        drawCircle(Th.sup, 80f, Offset(1195f, 165f), alpha = alpha)
        for (y in 0 until 5) for (x in 0 until 4) drawCircle(Th.acc, 4f, Offset(690f + x * 28, 130f + y * 28), alpha = alpha)
    }
}

// ---- time ----

/** Whole seconds left on a flow timer, ticking down; restarts when the timer changes. */
@Composable
fun secondsLeft(timer: Timer?): Int {
    if (timer == null) return 0
    var left by remember(timer.epoch) { mutableLongStateOf(timer.millis) }
    LaunchedEffect(timer.epoch) {
        val start = System.nanoTime()
        while (left > 0) {
            delay(100)
            left = (timer.millis - (System.nanoTime() - start) / 1_000_000).coerceAtLeast(0)
        }
    }
    return ((left + 999) / 1000).toInt()
}

/** 1.0 -> 0.0 over a timer's life, for countdown bars. */
@Composable
fun fractionLeft(timer: Timer?): Float {
    if (timer == null) return 0f
    var f by remember(timer.epoch) { androidx.compose.runtime.mutableFloatStateOf(1f) }
    LaunchedEffect(timer.epoch) {
        val start = System.nanoTime()
        while (f > 0f) {
            delay(33)
            f = (1f - ((System.nanoTime() - start) / 1e6f) / timer.millis).coerceAtLeast(0f)
        }
    }
    return f
}

@Composable
fun TimeBar(timer: Timer?, modifier: Modifier) {
    val f = fractionLeft(timer)
    Box(modifier.clip(RoundedCornerShape(7.dp)).background(Th.surf)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(f).background(Th.acc))
    }
}

// ---- images ----

/** Loads a JPEG/PNG from disk off the main thread. [key] forces a reload (e.g. after a retake). */
@Composable
fun rememberImage(file: File?, key: Any? = null): ImageBitmap? =
    produceState<ImageBitmap?>(null, file, key, file?.lastModified()) {
        value = file?.takeIf { it.exists() }?.let { f ->
            withContext(Dispatchers.IO) {
                BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 2 })?.asImageBitmap()
            }
        }
    }.value

fun lookFilter(index: Int): ColorFilter? = Looks[index].matrix?.let { ColorFilter.colorMatrix(ColorMatrix(it.array)) }

@Composable
fun Photo(img: ImageBitmap?, modifier: Modifier, look: Int = 0, radius: Number = 12) {
    Box(modifier.clip(RoundedCornerShape(radius.toFloat().dp)).background(Th.surf)) {
        if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, colorFilter = lookFilter(look))
    }
}

/** On-screen QR card for the gallery link. */
@Composable
fun QrCard(url: String, size: Number, title: String, sub: String? = null, modifier: Modifier = Modifier) {
    val m = remember(url) { Qr.encode(url) }
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).background(Color.White).padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Canvas(Modifier.size(size.toFloat().dp)) {
            val q = 4 // quiet modules
            val cell = this.size.width / (m.size + 2 * q)
            for (y in 0 until m.size) for (x in 0 until m.size) if (m[x, y])
                drawRect(Th.bg, Offset((x + q) * cell, (y + q) * cell), Size(cell + 0.5f, cell + 0.5f))
        }
        Text(title, style = body(22, Th.bg, FontWeight.Bold), textAlign = TextAlign.Center)
        if (sub != null) Text(sub, style = body(16, Color(0xFF5A5468)), textAlign = TextAlign.Center)
    }
}

fun money(cents: Int) = "$" + "%d.%02d".format(cents / 100, cents % 100)
