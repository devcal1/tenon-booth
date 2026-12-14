package au.tenon.booth.print

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import au.tenon.booth.core.template.Box
import au.tenon.booth.core.template.Fill
import au.tenon.booth.core.template.Layout
import au.tenon.booth.core.template.Palette
import au.tenon.booth.core.template.Placed
import au.tenon.booth.core.template.Qr
import au.tenon.booth.core.template.Role
import au.tenon.booth.core.template.Template
import au.tenon.booth.core.template.Zone

/** Everything that goes onto one print sheet. */
class PrintJob(
    val template: Template,
    /** "twin" or "postcard". */
    val format: String,
    val fill: Fill,
    val palette: Palette,
    /** Kept photos in pose order (pose 1 first). */
    val photos: List<Bitmap>,
    /** Gallery link encoded in the QR. */
    val qrText: String,
    val logo: Bitmap? = null,
    /** Repeating background art (tiled from the sheet's top-left, so Twin Card halves match at the cut). */
    val pattern: Bitmap? = null,
    /** See-through frame art, drawn over the photos and under the plaque. Sized to the piece. */
    val overlay: Bitmap? = null,
    /** The guest's chosen look. Applies to photos only; venue colours stay in colour. */
    val photoFilter: ColorFilter? = null,
    /**
     * If set, text zones are handed here (zone, box, colour) instead of drawn. Used to make text-free
     * sheets for trying fonts on the review pages.
     */
    val textOut: ((Placed, Long) -> Unit)? = null,
    /** Print fonts. The app passes [PrintType.fredoka]; the system sans is a fallback. */
    val type: PrintType = PrintType.system,
)

/**
 * Draws a template onto a 1200x1800 sheet at 300 dpi. All positions come from [Layout]; this class
 * only paints. Text is set in [PrintType] (Fredoka).
 */
object PrintRenderer {

    fun render(job: PrintJob): Bitmap {
        val t = job.template
        val bmp = Bitmap.createBitmap(t.sheet.w, t.sheet.h, Bitmap.Config.ARGB_8888)
        draw(Canvas(bmp), job)
        return bmp
    }

    fun draw(c: Canvas, job: PrintJob) {
        val f = job.template.format(job.format)
        val placed = Layout.sheet(job.template, job.format, job.fill.copy(hasLogo = job.logo != null, hasOverlay = job.overlay != null))
        val qr = Qr.encode(job.qrText)
        // Zones that come after a panel and sit inside it take its colours (text on the plaque).
        val surfaces = placed.filter { it.zone.role == Role.PANEL || it.zone.role == Role.BACKGROUND }

        for (p in placed) {
            val z = p.zone
            when (z.role) {
                Role.BACKGROUND -> {
                    fillZone(c, p, job.palette.slot(z.fill))
                    if (job.pattern != null && z.art != null) tile(c, p.box, job.pattern)
                }
                Role.PANEL, Role.RULE -> fillZone(c, p, job.palette.slot(z.fill))
                Role.PHOTO -> job.photos.getOrNull((z.pose ?: 1) - 1)?.let { photo(c, p, it, job.photoFilter) }
                Role.OVERLAY -> job.overlay?.let { c.drawBitmap(it, null, p.box.rectF(), Paint(Paint.FILTER_BITMAP_FLAG)) }
                Role.LOGO -> job.logo?.let { logo(c, p.box, it) }
                Role.QR -> qr(c, p.box, z.quiet ?: 0, qr)
                in Role.TEXT -> {
                    val surface = surfaces.lastOrNull { it !== p && it.box.contains(p.box) && placed.indexOf(it) < placed.indexOf(p) }
                    val (ink, accent) = job.palette.inkOn(surface?.zone?.fill)
                    val colour = if (z.role == Role.TAGLINE || z.role == Role.CAPTION) accent else ink
                    job.textOut?.invoke(p, colour) ?: text(c, p, colour, job)
                }
            }
        }
    }

    // ---- painting helpers ----

    private fun Box.rectF() = RectF(x.toFloat(), y.toFloat(), right.toFloat(), bottom.toFloat())
    private fun Box.contains(o: Box) = o.x >= x && o.y >= y && o.right <= right && o.bottom <= bottom

    private fun shape(p: Placed): Path {
        val r = p.zone.r
        val radii = intArrayOf(r.tl, r.tl, r.tr, r.tr, r.br, r.br, r.bl, r.bl).map { it.toFloat() }.toFloatArray()
        return Path().apply { addRoundRect(p.box.rectF(), radii, Path.Direction.CW) }
    }

    private fun fillZone(c: Canvas, p: Placed, argb: Long) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb.toInt() }
        if (p.zone.r.isZero) c.drawRect(p.box.rectF(), paint) else c.drawPath(shape(p), paint)
    }

    private fun tile(c: Canvas, box: Box, art: Bitmap) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(art, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
        c.drawRect(box.rectF(), paint)
    }

    private fun photo(c: Canvas, p: Placed, src: Bitmap, filter: ColorFilter?) {
        val crop = Layout.coverCrop(src.width, src.height, p.box.w, p.box.h, p.zone.focus)
        val dst = p.box.rectF()
        val x = crop.x.toInt().coerceIn(0, src.width - 1)
        val y = crop.y.toInt().coerceIn(0, src.height - 1)
        val cropped = Bitmap.createBitmap(src, x, y, crop.w.toInt().coerceIn(1, src.width - x), crop.h.toInt().coerceIn(1, src.height - y))
        val img = shrinkByAveraging(cropped, dst.width(), dst.height())
        val m = Matrix().apply {
            setRectToRect(RectF(0f, 0f, img.width.toFloat(), img.height.toFloat()), dst, Matrix.ScaleToFit.FILL)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(img, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(m) }
            colorFilter = filter
        }
        if (p.zone.r.isZero) c.drawRect(dst, paint) else c.drawPath(shape(p), paint)
    }

    /**
     * Shrink [b] to about [w] x [h] by true area averaging: each output pixel is the weighted mean of
     * exactly the source pixels it covers. Drawing a big photo straight into a small window only
     * samples some rows, which turned the tablet camera's fine 4-row sensor pattern into visible
     * stripes on the prints (2026-12-15). Photos already near the window size are left as they are.
     */
    internal fun shrinkByAveraging(b: Bitmap, w: Float, h: Float): Bitmap {
        val dw = kotlin.math.ceil(w).toInt().coerceAtLeast(1)
        val dh = kotlin.math.ceil(h).toInt().coerceAtLeast(1)
        if (b.width < dw * 1.5 && b.height < dh * 1.5) return b
        val sw = b.width; val sh = b.height
        val src = IntArray(sw * sh).also { b.getPixels(it, 0, sw, 0, 0, sw, sh) }
        // Horizontal pass: sw -> dw, per channel (a, r, g, b).
        val tmp = FloatArray(dw * sh * 4)
        val fx = sw.toFloat() / dw
        for (x in 0 until dw) {
            val x0 = x * fx; val x1 = x0 + fx
            for (y in 0 until sh) {
                var a = 0f; var r = 0f; var g = 0f; var bl = 0f
                var sx = x0.toInt()
                while (sx < x1 && sx < sw) {
                    val wgt = minOf(x1, sx + 1f) - maxOf(x0, sx.toFloat())
                    val p = src[y * sw + sx]
                    a += wgt * (p ushr 24); r += wgt * ((p shr 16) and 0xFF); g += wgt * ((p shr 8) and 0xFF); bl += wgt * (p and 0xFF)
                    sx++
                }
                val o = (y * dw + x) * 4
                tmp[o] = a / fx; tmp[o + 1] = r / fx; tmp[o + 2] = g / fx; tmp[o + 3] = bl / fx
            }
        }
        // Vertical pass: sh -> dh.
        val out = IntArray(dw * dh)
        val fy = sh.toFloat() / dh
        for (y in 0 until dh) {
            val y0 = y * fy; val y1 = y0 + fy
            for (x in 0 until dw) {
                var a = 0f; var r = 0f; var g = 0f; var bl = 0f
                var sy = y0.toInt()
                while (sy < y1 && sy < sh) {
                    val wgt = minOf(y1, sy + 1f) - maxOf(y0, sy.toFloat())
                    val o = (sy * dw + x) * 4
                    a += wgt * tmp[o]; r += wgt * tmp[o + 1]; g += wgt * tmp[o + 2]; bl += wgt * tmp[o + 3]
                    sy++
                }
                fun c(v: Float) = (v / fy + 0.5f).toInt().coerceIn(0, 255)
                out[y * dw + x] = (c(a) shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(bl)
            }
        }
        return Bitmap.createBitmap(out, dw, dh, Bitmap.Config.ARGB_8888)
    }

    private fun logo(c: Canvas, box: Box, src: Bitmap) {
        val b = Layout.containFit(src.width, src.height, box)
        c.drawBitmap(src, null, b.rectF(), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    }

    /** QR on white with its quiet zone, modules snapped to whole pixels so they print crisp. */
    private fun qr(c: Canvas, box: Box, quiet: Int, m: au.tenon.booth.core.template.QrModules) {
        val white = Paint().apply { color = 0xFFFFFFFF.toInt() }
        c.drawRect(box.rectF(), white)
        val inner = box.w - 2 * quiet
        val module = (inner / m.size).toInt().coerceAtLeast(1)
        val codeSize = module * m.size
        val ox = (box.x + (box.w - codeSize) / 2).toInt()
        val oy = (box.y + (box.h - codeSize) / 2).toInt()
        val black = Paint().apply { color = 0xFF000000.toInt() }
        for (y in 0 until m.size) for (x in 0 until m.size) if (m[x, y]) {
            c.drawRect(Rect(ox + x * module, oy + y * module, ox + (x + 1) * module, oy + (y + 1) * module), black)
        }
    }

    /** One line, narrowed then shrunk to fit the zone's width; the zone height sets the starting size. */
    private fun text(c: Canvas, p: Placed, argb: Long, job: PrintJob) {
        val z: Zone = p.zone
        val raw = p.text ?: return
        val st = job.type.style(z.role, job.template.template)
        val s = if (st.upper) raw.uppercase() else raw
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = argb.toInt()
            typeface = job.type.typeface(st.weight)
            letterSpacing = st.tracking
            if (st.alpha < 1f) alpha = (255 * st.alpha).toInt()
        }
        val lineH = (p.box.h / (z.lines ?: 1)).toFloat()
        paint.textSize = lineH * 0.8f * st.sizeMult
        if (st.narrow) for (wd in PrintType.WIDTHS) {
            paint.typeface = job.type.typeface(st.weight, wd)
            if (paint.measureText(s) <= p.box.w) break
        }
        val w = paint.measureText(s)
        if (w > p.box.w) paint.textSize *= (p.box.w / w).toFloat()
        val fm = paint.fontMetrics
        val baseline = (p.box.y + p.box.h / 2).toFloat() - (fm.ascent + fm.descent) / 2
        val x = when (z.align) {
            "center" -> { paint.textAlign = Paint.Align.CENTER; (p.box.x + p.box.w / 2).toFloat() }
            "right" -> { paint.textAlign = Paint.Align.RIGHT; p.box.right.toFloat() }
            else -> p.box.x.toFloat()
        }
        c.drawText(s, x, baseline, paint)
    }
}
