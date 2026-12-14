package au.tenon.booth.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import au.tenon.booth.core.flow.BoothMode
import au.tenon.booth.core.flow.Event
import au.tenon.booth.core.flow.Prices
import au.tenon.booth.core.flow.Product
import au.tenon.booth.core.flow.Session
import au.tenon.booth.core.flow.State
import au.tenon.booth.print.Looks
import kotlinx.coroutines.delay
import java.io.File

/** What the screens need from the app, kept small so screenshot tests can supply fakes. */
class ScreenEnv(
    val send: (Event) -> Unit,
    val photo: (sessionId: String, pose: Int) -> File,
    val sheet: File?,
    val prices: Prices,
    val freeEvent: Boolean,
    val galleryUrl: (sessionId: String) -> String,
    val recompose: (Session) -> Unit,
    /** Live camera preview. A placeholder until CameraX is wired up on the tablet. */
    val livePreview: @Composable () -> Unit = { FakeLive() },
)

private val PROMPTS = listOf("Squish up!", "Go big!", "Silly one!", "Pull a face!")
private fun Product.label() = when (this) { Product.TwinCards -> "Twin Cards"; Product.Postcard -> "The Postcard"; Product.DigitalOnly -> "Digital only" }
private fun Product.line() = when (this) {
    Product.TwinCards -> "Two matching cards. One each."
    Product.Postcard -> "One big postcard. Room for the whole gang."
    Product.DigitalOnly -> "Photos and a GIF on your phone. No print."
}
private fun Product.what() = when (this) { Product.TwinCards -> "cards"; Product.Postcard -> "postcard"; Product.DigitalOnly -> "photos" }

@Composable
fun Screen(state: State, env: ScreenEnv) {
    Box(Modifier.fillMaxSize()) {
        when (state) {
            is State.Attract -> if (state.mode == BoothMode.BackSoon && !env.freeEvent) BackSoon() else Attract(state.mode, env)
            is State.Choose -> Choose(state, env)
            is State.Pay -> Pay(state, env)
            is State.OnTheHouse -> OnTheHouse(state, env)
            is State.Declined -> Declined(state, env)
            is State.GetReady -> GetReady(state, env)
            is State.Countdown -> Countdown(state, env)
            is State.Capturing -> Capturing(state, env)
            is State.Preview -> Preview(state, env)
            is State.Review -> Review(state, env)
            is State.PayExtras -> PayExtras(state, env)
            is State.Printing -> Printing(state, env)
            is State.ThankYou -> ThankYou(state, env)
            is State.PrintFailed -> PrintFailed(state, env)
            is State.CameraFailed -> CameraFailed(state, env)
        }
    }
}

// ---------------------------------------------------------------- 0 · Attract

@Composable
private fun StateChip(mode: BoothMode, free: Boolean) = when {
    free -> Chip("Free tonight · no card needed")
    mode == BoothMode.DigitalOnlyToday -> Chip("Digital only today", Th.warn)
    mode == BoothMode.BackSoon -> Chip("Back soon", Th.bad)
    else -> Chip("Open · prints and digital")
}

@Composable
private fun BoxScope.Attract(mode: BoothMode, env: ScreenEnv) {
    val digital = mode == BoothMode.DigitalOnlyToday
    Box(Modifier.fillMaxSize().tap { env.send(Event.Tap) }) {
        Art(0.35f)
        Bar { StateChip(mode, env.freeEvent) }
        Head("Scooch in.", 168, Modifier.at(56, 118))
        Lead(
            if (digital) "Prints are unavailable right now. Photos and a GIF go straight to your phone."
            else "Room for one more. Three poses, two cards to share, and a gallery on your phone.",
            Modifier.at(60, 304, 900),
        )
        val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(1f, 1.04f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "p")
        Row(Modifier.at(56, 400), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Cta("Tap anywhere to start →", Modifier.height(112.dp).graphicsLayer { scaleX = pulse; scaleY = pulse }, size = 44) { env.send(Event.Tap) }
            Fine(
                when {
                    digital -> "Digital only today · ${money(env.prices.digitalOnly)}\nCard only, no cash"
                    env.freeEvent -> "Free tonight\nNo card needed"
                    else -> "Twin Cards from ${money(env.prices.twinCards)}\nCard only, no cash"
                },
            )
        }
        // Sample cards along the bottom.
        val tints = listOf(Th.brand, Th.acc, Th.sup, Color(0xFF2DE2E6))
        for (i in 0 until 4) SampleCard(tints[i], tints[(i + 1) % 4], Modifier.at(34 + i * 310, 566 + (i % 2) * 26).rotate(if (i % 2 == 1) 4f else -4f))
    }
}

/** A stand-in Twin Card for the attract loop (real sample prints come from the venue's template). */
@Composable
private fun SampleCard(a: Color, b: Color, modifier: Modifier) {
    Box(modifier.width(296.dp).height(222.dp).shadow(16.dp, RoundedCornerShape(6.dp)).background(Color.White).padding(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.width(186.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.fillMaxWidth().height(134.dp).clip(RoundedCornerShape(60.dp, 60.dp, 6.dp, 6.dp)).background(Brush.linearGradient(listOf(a, Th.bg))))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.width(90.dp).height(62.dp).clip(RoundedCornerShape(30.dp, 30.dp, 4.dp, 4.dp)).background(Brush.linearGradient(listOf(b, Th.bg))))
                    Box(Modifier.width(90.dp).height(62.dp).clip(RoundedCornerShape(30.dp, 30.dp, 4.dp, 4.dp)).background(Brush.linearGradient(listOf(a, b))))
                }
            }
            Column(Modifier.fillMaxSize().clip(RoundedCornerShape(40.dp, 40.dp, 6.dp, 6.dp)).background(Color(0xFFF4F1EC)),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Mark(34, knock = Color.White)
                Spacer(Modifier.height(6.dp))
                Box(Modifier.size(44.dp).background(Th.bg))
            }
        }
    }
}

@Composable
private fun BoxScope.BackSoon() {
    Art(0.14f)
    Bar { Chip("Back soon", Th.bad) }
    PlainBlock(Modifier.at(140, 220, 1000), icon = "…", iconBg = Th.surf, iconFg = Th.fg,
        title = "Back soon",
        body = "Card payments are offline right now, so this booth is taking a short break. Sorry about that.",
        note = "Please try again in a little while.")
}

// ---------------------------------------------------------------- 1 · Choose

@Composable
private fun BoxScope.Choose(s: State.Choose, env: ScreenEnv) {
    Art(0.08f)
    Bar { StateChip(s.mode, env.freeEvent) }
    Head("Pick your print.", 58, Modifier.at(56, 114))
    Product.entries.forEachIndexed { i, p ->
        val off = p.prints && s.mode != BoothMode.Normal
        val price = if (env.freeEvent) "Free" else money(env.prices.of(p))
        Row(
            Modifier.at(56, 188 + i * 162, 1168, 148).clip(RoundedCornerShape(22.dp)).background(Th.surf)
                .alpha(if (off) 0.35f else 1f).clickable(enabled = !off) { env.send(Event.ChooseProduct(p)) }
                .padding(horizontal = 24.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            ProductIcon(p, Modifier.width(190.dp).height(130.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Head(p.label(), 44)
                Text(if (off) "Unavailable today" else "${p.line()} ${p.poses} poses.", style = body(23, Th.mut))
            }
            Text(price, style = head(68, Th.acc))
            Text("›", style = head(54, Th.mut))
        }
    }
    Cta("← Back", Modifier.at(56, 690).height(96.dp), ghost = true, size = 32) { env.send(Event.Back) }
    Fine("Back to start in ${secondsLeft(s.timer)} s", Modifier.at(330, 722))
}

@Composable
private fun ProductIcon(p: Product, modifier: Modifier) = Box(modifier, contentAlignment = Alignment.Center) {
    when (p) {
        Product.TwinCards -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(2) { Box(Modifier.width(84.dp).height(63.dp).rotate(if (it == 0) -5f else 5f).background(Color.White).padding(5.dp)) { Box(Modifier.fillMaxSize().clip(RoundedCornerShape(22.dp, 22.dp, 3.dp, 3.dp)).background(Th.brand)) } }
        }
        Product.Postcard -> Box(Modifier.width(84.dp).height(126.dp).background(Color.White).padding(6.dp)) {
            Box(Modifier.fillMaxWidth().height(62.dp).clip(RoundedCornerShape(36.dp, 36.dp, 3.dp, 3.dp)).background(Th.sup))
        }
        Product.DigitalOnly -> Box(Modifier.width(70.dp).height(126.dp).clip(RoundedCornerShape(12.dp)).background(Th.bg).border(4.dp, Color.White, RoundedCornerShape(12.dp)).padding(8.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { repeat(3) { Box(Modifier.fillMaxWidth().height(30.dp).background(Th.acc.copy(alpha = 0.6f + it * 0.13f))) } }
        }
    }
}

// ---------------------------------------------------------------- 2 · Pay

@Composable
private fun BoxScope.Pay(s: State.Pay, env: ScreenEnv) {
    Art(0.08f)
    Bar { Chip(s.product.label(), Th.brand) }
    Head("Tap card. Then pose.", 96, Modifier.at(56, 130, 800))
    Text(money(s.amountCents), Modifier.at(56, 380, 800), style = head(200, Th.acc))
    Lead("${s.product.label()} · ${s.product.poses} poses", Modifier.at(60, 580, 700))
    Cta("← Cancel", Modifier.at(56, 676).height(96.dp), ghost = true, size = 32) { env.send(Event.Back) }
    Fine("Cancels in ${secondsLeft(s.timer)} s", Modifier.at(390, 708))
    Beacon("Tap here")
}

/** The lime circle in the corner pointing at the card reader below the screen. */
@Composable
private fun BoxScope.Beacon(label: String) {
    val ring by rememberInfiniteTransition(label = "ring").animateFloat(1f, 1.45f, infiniteRepeatable(tween(1800)), label = "r")
    Canvas(Modifier.at(800, 300, 520, 520)) {
        drawCircle(Th.acc, size.width / 2 * ring, center, alpha = (1.45f - ring) / 0.45f * 0.9f, style = androidx.compose.ui.graphics.drawscope.Stroke(6f))
        drawCircle(Th.acc, size.width / 2, center)
    }
    Column(Modifier.at(950, 430, 300), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TapIcon(Th.onAcc, Modifier.size(120.dp))
        Head(label, 46, color = Th.onAcc)
        Text("↓", Modifier.rotate(-35f), style = head(90, Th.onAcc))
    }
}

@Composable
fun TapIcon(color: Color, modifier: Modifier) = Canvas(modifier) {
    val s = size.width / 48f
    val st = androidx.compose.ui.graphics.drawscope.Stroke(4.5f * s, cap = androidx.compose.ui.graphics.StrokeCap.Round)
    listOf(12f to 7f, 20f to 12f, 28f to 17f).forEach { (r, _) ->
        drawArc(color, -50f, 100f, false, Offset((1f - r) * s, (24f - r) * s), androidx.compose.ui.geometry.Size(2 * r * s, 2 * r * s), style = st)
    }
}

@Composable
private fun BoxScope.OnTheHouse(s: State.OnTheHouse, env: ScreenEnv) {
    Art(0.08f)
    Bar { Chip(s.session.product.label(), Th.brand) }
    Head("On the house.", 96, Modifier.at(56, 130, 800))
    Text("Free", Modifier.at(56, 380, 800), style = head(200, Th.acc))
    Lead("Tonight’s on the host. No card needed.", Modifier.at(60, 580, 700))
    Cta("Let’s go →", Modifier.at(760, 610, 464, 130), size = 56) { env.send(Event.Tap) }
    Fine("Starting in ${secondsLeft(s.timer)} s", Modifier.at(56, 716))
}

@Composable
private fun BoxScope.Declined(s: State.Declined, env: ScreenEnv) {
    Art(0.1f)
    Bar()
    PlainBlock(Modifier.at(140, 170, 1000), title = "Payment didn’t go through",
        body = "Nothing has been charged. You can try again, or go back and choose something else.") {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            PlainButton("Try again") { env.send(Event.TryAgain) }
            PlainButton("Go back", ghost = true) { env.send(Event.Back) }
        }
        Fine("Back to start in ${secondsLeft(s.timer)} s")
    }
}

// ---------------------------------------------------------------- 3–4 · Mirror

@Composable
private fun BoxScope.Mirror(alpha: Float = 1f, live: @Composable () -> Unit) {
    Box(Modifier.at(107, 0, 1066, 800).alpha(alpha)) { live() }
}

/** Pose markers in the left gutter: done ✓, current ringed. */
@Composable
private fun BoxScope.Gutter(session: Session, current: Int) {
    Column(Modifier.at(0, 0, 107, 800), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
        for (p in 1..session.product.poses) {
            val done = p in session.captured
            Box(
                Modifier.size(58.dp).clip(CircleShape)
                    .background(if (done) Th.acc else Color.Transparent)
                    .border(if (p == current) 6.dp else 4.dp, Th.acc, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Text(if (done) "✓" else "$p", style = body(24, if (done) Th.onAcc else Th.fg, FontWeight.ExtraBold)) }
        }
    }
}

@Composable
private fun BoxScope.GetReady(s: State.GetReady, env: ScreenEnv) {
    Mirror { env.livePreview() }
    Gutter(s.session, firstMissing(s.session))
    Sticker("▲ Eyes on the camera up top", Modifier.align(Alignment.TopCenter).padding(top = 14.dp), bg = Th.acc, fg = Th.onAcc, size = 30)
    Sticker(if (s.session.paidCents > 0) "Paid! Everyone in?" else "Sorted! Everyone in?", Modifier.at(150, 110), size = 46, angle = -4f)
    Cta("Ready!", Modifier.at(370, 590, 540, 150), size = 92) { env.send(Event.Ready) }
    Sticker(
        "${s.session.product.poses} poses · one retake each · starts by itself in ${secondsLeft(s.timer)} s",
        Modifier.align(Alignment.TopCenter).padding(top = 752.dp), bg = Color(0xCC0A0812), size = 20,
    )
}

private fun firstMissing(s: Session) = (1..s.product.poses).firstOrNull { it !in s.captured } ?: s.product.poses

@Composable
private fun BoxScope.Countdown(s: State.Countdown, env: ScreenEnv) {
    val left = secondsLeft(s.timer)
    val f = fractionLeft(s.timer)
    // The last second: the mirror goes dark so everyone looks up at the lens.
    val eyesUp = left <= 1
    Mirror(if (eyesUp) 0.06f else 1f) { env.livePreview() }
    Gutter(s.session, s.pose)
    // Top edge bar closes in on the lens.
    Box(Modifier.align(Alignment.TopCenter).width((W * (0.04f + 0.96f * f)).dp).height(20.dp).background(Th.acc))
    Text("$left", Modifier.at(490, 18, 300), style = head(290, Color.White), textAlign = TextAlign.Center)
    if (eyesUp) Column(Modifier.at(0, 320, 1280), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Head("▲ Eyes up here ▲", 96, color = Th.acc)
        Lead("Look at the little camera, not the screen.")
    }
    val last = s.pose == s.session.product.poses
    Sticker(
        "Pose ${s.pose} of ${s.session.product.poses} · " + (if (last) "Last one. Make it count!" else PROMPTS[(s.pose - 1) % PROMPTS.size]),
        Modifier.align(Alignment.TopCenter).padding(top = 690.dp), size = 44,
    )
}

@Composable
private fun BoxScope.Capturing(s: State.Capturing, env: ScreenEnv) {
    Gutter(s.session, s.pose)
    Box(Modifier.fillMaxSize().background(Color.White))   // flash
}

@Composable
private fun BoxScope.Preview(s: State.Preview, env: ScreenEnv) {
    val img = rememberImage(env.photo(s.session.id, s.pose), s.timer.epoch)
    Art(0.1f)
    Gutter(s.session, s.pose)
    Column(
        Modifier.at(280, 30, 720, 594).rotate(-2f).shadow(20.dp).background(Color.White).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Photo(img, Modifier.width(688.dp).height(516.dp), radius = 0)
        Text("POSE ${s.pose} OF ${s.session.product.poses} · GOT IT!", Modifier.padding(top = 14.dp), style = head(30, Th.bg))
    }
    if (s.canRetake) Cta("↺ Retake", Modifier.at(130, 656, 400, 116), small = "one go per pose", ghost = true) { env.send(Event.Retake) }
    else Fine("Retake used for this pose.", Modifier.at(130, 694, 400))
    val last = s.pose == s.session.product.poses
    Cta("Love it →", Modifier.at(556, 656, 594, 116), small = (if (last) "your photos" else "next pose") + " in ${secondsLeft(s.timer)} s") { env.send(Event.Keep) }
    TimeBar(s.timer, Modifier.at(556, 784, 594, 10))
}

// ---------------------------------------------------------------- 5 · Review

@Composable
private fun BoxScope.Review(s: State.Review, env: ScreenEnv) {
    val session = s.session
    var extras by remember(session.id) { mutableIntStateOf(0) }
    val look = session.filter
    LaunchedEffect(look) { if (session.product.prints) env.recompose(session) }

    Box(Modifier.fillMaxSize().tap { env.send(Event.Tap) }) {
        Art(0.05f)
        Head("Oh, that’s a keeper.", 44, Modifier.at(140, 36, 1000), align = TextAlign.Center)
        val sheet = rememberImage(env.sheet, look)
        when (session.product) {
            Product.TwinCards -> {
                // The 4x6 sheet is two landscape cards stacked; show them side by side with the cut between.
                SheetHalf(sheet, top = true, Modifier.at(180, 104, 448, 336))
                SheetHalf(sheet, top = false, Modifier.at(652, 104, 448, 336))
                Box(Modifier.at(639, 92, 2, 360).background(Th.mut.copy(alpha = 0.5f)))
            }
            Product.Postcard -> {
                Box(Modifier.at(488, 92, 304, 456).shadow(12.dp).background(Color.White)) {
                    if (sheet != null) Image(sheet, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                }
                Column(Modifier.at(840, 200, 260), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Flipbook(session, env, look, 200)
                    Fine("Flipbook GIF in your gallery", size = 18)
                }
            }
            Product.DigitalOnly -> Column(Modifier.at(370, 96), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (row in 0 until 2) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (c in 0 until 2) {
                        val pose = row * 2 + c + 1
                        Photo(rememberImage(env.photo(session.id, pose)), Modifier.width(264.dp).height(198.dp).border(4.dp, Color.White, RoundedCornerShape(10.dp)), look, 10)
                    }
                }
            }
        }
        val n = Looks.all.size
        Circle("‹", Modifier.at(40, 216)) { env.send(Event.SelectFilter((look - 1 + n) % n)) }
        Circle("›", Modifier.at(1136, 216)) { env.send(Event.SelectFilter((look + 1) % n)) }
        Column(Modifier.at(140, if (session.product == Product.TwinCards) 462 else 556, 1000), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Look ${look + 1} of $n · ", style = body(23, Th.mut, FontWeight.SemiBold))
                Head(Looks[look].name, if (session.product == Product.TwinCards) 46 else 34)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (i in 0 until n) Box(Modifier.size(22.dp).clip(CircleShape).background(if (i == look) Th.acc else Th.surf).clickable { env.send(Event.SelectFilter(i)) })
            }
        }
        if (session.product.prints) {
            Row(
                Modifier.at(56, 656, 470, 112).clip(RoundedCornerShape(18.dp)).background(Th.surf).padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Extra " + if (session.product == Product.TwinCards) "card pairs" else "postcards", style = body(25, Th.fg, FontWeight.Bold))
                    Text(if (env.freeEvent) "Free tonight" else "+${money(env.prices.extraCopy)} each · one more card tap", style = body(18, Th.mut))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Circle("−", size = 72) { extras = (extras - 1).coerceAtLeast(0); env.send(Event.Tap) }
                    Text("$extras", Modifier.width(44.dp), style = head(52), textAlign = TextAlign.Center)
                    Circle("+", size = 72) { extras = (extras + 1).coerceAtMost(3); env.send(Event.Tap) }
                }
            }
            if (session.product == Product.TwinCards) Box(Modifier.at(548, 656)) { Flipbook(session, env, look, 149) }
        } else Box(Modifier.at(56, 656)) { Flipbook(session, env, look, 149) }
        Cta(
            if (session.product.prints) "Print →" else "Finish →", Modifier.at(720, 656, 504, 112),
            small = "by itself in ${secondsLeft(s.timer)} s", size = 50,
        ) { env.send(Event.Print(extras)) }
    }
}

@Composable
private fun SheetHalf(sheet: ImageBitmap?, top: Boolean, modifier: Modifier) {
    Box(modifier.shadow(12.dp).background(Color.White)) {
        if (sheet != null) Canvas(Modifier.fillMaxSize()) {
            val half = sheet.height / 2
            drawImage(
                sheet, srcOffset = androidx.compose.ui.unit.IntOffset(0, if (top) 0 else half),
                srcSize = androidx.compose.ui.unit.IntSize(sheet.width, half),
                dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()),
            )
        }
    }
}

/** The poses cycling like the gallery's flipbook GIF. */
@Composable
private fun Flipbook(session: Session, env: ScreenEnv, look: Int, width: Int) {
    var frame by remember { mutableIntStateOf(1) }
    LaunchedEffect(session.id) { while (true) { delay(450); frame = frame % session.product.poses + 1 } }
    Box(Modifier.width(width.dp).height((width * 0.75f).dp)) {
        Photo(rememberImage(env.photo(session.id, frame)), Modifier.fillMaxSize(), look, 10)
        Text("GIF", Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(Th.acc).padding(horizontal = 8.dp, vertical = 5.dp),
            style = body(15, Th.onAcc, FontWeight.ExtraBold))
    }
}

@Composable
private fun BoxScope.PayExtras(s: State.PayExtras, env: ScreenEnv) {
    Art(0.1f)
    Bar { Chip("Photos saved") }
    Column(Modifier.at(56, 150, 760), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("EXTRA COPIES", style = body(22, Th.brand, FontWeight.Bold))
        Head("One more tap.", 72)
        Text(money(s.amountCents), style = head(150, Th.acc))
        Lead("${s.copies} extra × ${money(env.prices.extraCopy)}. Tap your card on the reader.")
    }
    Fine("Prints without extras in ${secondsLeft(s.timer)} s", Modifier.at(56, 632))
    Cta("Skip extras, just print", Modifier.at(56, 676).height(96.dp), ghost = true, size = 30) { env.send(Event.SkipExtras) }
    Column(
        Modifier.at(860, 480, 364, 320).clip(RoundedCornerShape(28.dp, 28.dp, 0.dp, 0.dp)).background(Th.acc),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        TapIcon(Th.onAcc, Modifier.size(110.dp))
        Head("Reader’s down here", 30, color = Th.onAcc)
        Text("↓", style = head(80, Th.onAcc))
    }
}

// ---------------------------------------------------------------- 6–7 · Printing, thanks

@Composable
private fun BoxScope.Printing(s: State.Printing, env: ScreenEnv) {
    // ~25 s a sheet; a fixed estimate until the print agent reports progress (Stage 3).
    val total = 25 * s.sheets
    var left by remember(s.session.id) { mutableIntStateOf(total) }
    LaunchedEffect(s.session.id) { while (left > 1) { delay(1000); left-- } }
    Art(0.1f)
    Head("Printing. Don’t wander off.", 84, Modifier.at(56, 50, 1168))
    Text("$left", Modifier.at(56, 250, 420), style = head(300, Th.acc))
    Lead("seconds to go" + if (s.sheets > 1) " · ${s.sheets} sheets" else "", Modifier.at(60, 560, 420))
    Box(Modifier.at(0, 780, 1280, 20).background(Th.surf)) { Box(Modifier.fillMaxHeight().fillMaxWidth(1f - left / total.toFloat()).background(Th.acc)) }
    val sheet = rememberImage(env.sheet)
    Box(Modifier.at(520, 250, 200, 300).rotate(-4f).shadow(14.dp).background(Color.White)) {
        if (sheet != null) Image(sheet, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    }
    QrCard(env.galleryUrl(s.session.id), 290, "Scan for your gallery", "While you wait", Modifier.at(884, 236, 340).rotate(3f))
}

@Composable
private fun BoxScope.ThankYou(s: State.ThankYou, env: ScreenEnv) {
    val digital = !s.session.product.prints
    Art(0.25f)
    Bar()
    Head("Go on, show everyone.", 108, Modifier.at(56, 130, 820))
    QrCard(env.galleryUrl(s.session.id), 280, "Scan for your gallery", "Photos and your flipbook GIF", Modifier.at(900, 130, 324))
    if (digital) Lead("Your photos and flipbook GIF are in your gallery. Scan the code.", Modifier.at(60, 500, 760))
    else Sticker(
        "↓  Your ${s.session.product.what()} ${if (s.session.product == Product.Postcard) "is" else "are"} in the tray below  ↓",
        Modifier.at(56, 520), bg = Th.acc, fg = Th.onAcc, size = 40,
    )
    Cta("Done", Modifier.at(56, 676).height(96.dp), size = 36) { env.send(Event.Done) }
    Fine("Closes in ${secondsLeft(s.timer)} s", Modifier.at(290, 708))
}

// ---------------------------------------------------------------- errors (plain: no caps, no slang)

@Composable
private fun PlainBlock(
    modifier: Modifier, title: String, body: String, note: String? = null,
    icon: String = "!", iconBg: Color = Th.warn, iconFg: Color = Th.bg,
    extra: @Composable () -> Unit = {},
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(22.dp)) {
        Box(Modifier.size(84.dp).clip(CircleShape).background(iconBg), contentAlignment = Alignment.Center) {
            Text(icon, style = body(54, iconFg, FontWeight.Black))
        }
        Text(title, style = body(62, Th.fg, FontWeight.Bold).copy(lineHeight = 67.sp()))
        Text(body, style = body(30, Th.mut))
        if (note != null) Text(note, style = body(24, Th.mut))
        extra()
    }
}

private fun Int.sp() = androidx.compose.ui.unit.TextUnit(this.toFloat(), androidx.compose.ui.unit.TextUnitType.Sp)

@Composable
private fun BoxScope.PrintFailed(s: State.PrintFailed, env: ScreenEnv) {
    val p = s.session.product
    Art(0.1f)
    Bar()
    val refund = if (s.refundedCents > 0) money(s.refundedCents) else null
    PlainBlock(
        Modifier.at(80, 170, 700),
        title = if (s.partial) "Sorry, your extra copies didn’t print" else "Sorry, your print didn’t come out",
        body = if (s.partial) "Your first ${p.what()} printed, but the extra copies didn’t. " +
            (refund?.let { "$it for the extras has been refunded to your card. " } ?: "") + "All your photos are in the gallery."
        else "Your photos are safe in the gallery. " + (refund?.let { "Your $it has been refunded to your card." } ?: "You haven’t been charged."),
        note = "Staff have been told. Scan the code to get your photos.",
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            PlainButton("Done") { env.send(Event.Done) }
            Fine("Closes in ${secondsLeft(s.timer)} s")
        }
    }
    QrCard(env.galleryUrl(s.session.id), 300, "Scan for your photos", "Works straight away, even if they’re still uploading", Modifier.at(860, 190, 340))
}

@Composable
private fun BoxScope.CameraFailed(s: State.CameraFailed, env: ScreenEnv) {
    Art(0.1f)
    Bar()
    PlainBlock(
        Modifier.at(140, 180, 1000),
        title = "Sorry, this booth needs a hand",
        body = "The camera has stopped working, so we can’t take your photos. " +
            if (s.refundedCents > 0) "Your ${money(s.refundedCents)} has been refunded to your card." else "You haven’t been charged.",
        note = "Staff have been told and will have it going again soon.",
    ) { Fine("This screen closes in ${secondsLeft(s.timer)} s") }
}

// ---------------------------------------------------------------- placeholder live preview

/** Stands in for the CameraX preview: a dim booth wall with three seated silhouettes. */
@Composable
fun FakeLive() {
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF3A3346), Color(0xFF241F2E))))) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Color(0x55FFFFFF)
            listOf(0.3f, 0.5f, 0.7f).forEach { x ->
                drawCircle(c, size.height * 0.13f, Offset(size.width * x, size.height * 0.42f))
                drawOval(c, Offset(size.width * x - size.height * 0.18f, size.height * 0.6f), androidx.compose.ui.geometry.Size(size.height * 0.36f, size.height * 0.6f))
            }
        }
        Row(
            Modifier.align(Alignment.BottomStart).padding(14.dp).clip(RoundedCornerShape(999.dp)).background(Color(0x8C000000)).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(Color(0xFFFF4B4B)))
            Text("LIVE · CAMERA PREVIEW", style = body(15, Color.White, FontWeight.Bold))
        }
    }
}
