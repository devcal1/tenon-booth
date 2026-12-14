package au.tenon.booth.hw

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import kotlinx.coroutines.delay
import java.io.File

/*
 * Stand-ins used until the real parts are wired up (and on a PC / emulator). Each can be told to fail
 * from the operator menu so the error screens can be tried without breaking anything.
 */

class FakeCamera(var fail: Boolean = false, private val millis: Long = 300) : Camera {
    private var shot = 0
    private val colours = listOf(0xFFFF3D7F, 0xFFC8F542, 0xFFB9A4FF, 0xFF2DE2E6).map { it.toInt() }

    override suspend fun capture(out: File) {
        delay(millis)
        if (fail) error("fake camera failure")
        val b = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val col = colours[shot++ % colours.size]
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 1600f, 1200f, col, 0xFF15121F.toInt(), Shader.TileMode.CLAMP) })
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCFFFFFF.toInt() }
        listOf(500f, 800f, 1100f).forEach { x -> c.drawCircle(x, 470f, 150f, p); c.drawOval(x - 210, 660f, x + 210, 1300f, p) }
        out.parentFile?.mkdirs()
        out.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
    }
}

class FakePayment(var decline: Boolean = false, private val millis: Long = 2_000) : PaymentTerminal {
    val refunds = mutableListOf<Pair<String?, Int>>()
    override suspend fun charge(cents: Int): PaymentResult {
        delay(millis)
        return if (decline) PaymentResult.Declined("fake decline") else PaymentResult.Approved
    }
    override suspend fun refund(sessionId: String?, cents: Int) { refunds += sessionId to cents }
}

class FakePrinter(
    var health: PrinterHealth = PrinterHealth.Ready,
    /** Stop after this many copies (simulates running out of media), or null to always succeed. */
    var stopAfter: Int? = null,
    private val millisPerSheet: Long = 25_000,
    /** Prints left on the roll, counted down as it prints; null if not simulated. */
    var remaining: Int? = null,
    private val capacity: Int = 150,
    private val lowAt: Int = 20,
) : Printer {
    val printed = mutableListOf<Pair<File, String>>()
    override suspend fun print(sheet: File, printMode: String, copies: Int): Int {
        var n = 0
        repeat(copies) {
            if (health != PrinterHealth.Ready || (stopAfter != null && n >= stopAfter!!)) return n
            delay(millisPerSheet)
            printed += sheet to printMode
            remaining = remaining?.minus(1)
            n++
        }
        return n
    }
    override suspend fun health() = health

    override suspend fun report() = PrinterReport(
        health,
        problem = if (health == PrinterHealth.OutOfMedia) "out_of_paper" else if (health == PrinterHealth.Ready) null else health.name.lowercase(),
        remaining = remaining,
        capacity = remaining?.let { capacity },
        low = remaining?.let { it <= lowAt } ?: false,
    )
}

class FakeLights : Lights {
    var on = false
        private set
    override fun set(on: Boolean) { this.on = on }
}
