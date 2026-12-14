package au.tenon.booth.core.template

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A rectangle in sheet pixels. Doubles for source crops; the renderer rounds as it needs. */
data class Box(val x: Double, val y: Double, val w: Double, val h: Double) {
    val right get() = x + w
    val bottom get() = y + h
}

/** What a venue (plus this session) supplies to fill a template. */
data class Fill(
    val name: String,
    /** Date by default, or an event name for hires. */
    val event: String,
    val tagline: String? = null,
    /** Postcard sign-off. Null uses the house default. */
    val message: String? = null,
    val hasLogo: Boolean = true,
    val hasOverlay: Boolean = false,
    val whiteLabel: Boolean = false,
) {
    companion object {
        const val DEFAULT_MESSAGE = "Thanks for squeezing in."
    }
}

/** One zone placed on the sheet, ready to draw, with any text resolved. */
data class Placed(val zone: Zone, val box: Box, val text: String? = null)

object Layout {

    /**
     * Every zone to draw on the whole sheet, in draw order (JSON order), repeated at each
     * [Format.repeatAt] offset. Zones with nothing to show are left out; their space stays empty
     * (nothing else moves, so a venue can change plan without a new template).
     */
    fun sheet(t: Template, formatKey: String, fill: Fill): List<Placed> {
        val f = t.format(formatKey)
        val one = f.zones.mapNotNull { z -> resolve(z, fill) }
        return f.repeatAt.flatMap { off ->
            one.map { p -> p.copy(box = p.box.copy(x = p.box.x + off.x, y = p.box.y + off.y)) }
        }
    }

    private fun resolve(z: Zone, fill: Fill): Placed? {
        val box = Box(z.x.toDouble(), z.y.toDouble(), z.w.toDouble(), z.h.toDouble())
        if (z.whiteLabel == "hidden" && fill.whiteLabel) return null
        return when (z.role) {
            Role.OVERLAY -> if (fill.hasOverlay) Placed(z, box) else null
            Role.LOGO -> if (fill.hasLogo) Placed(z, box) else null
            Role.NAME -> Placed(z, box, fill.name)
            Role.EVENT -> Placed(z, box, fill.event)
            Role.TAGLINE -> fill.tagline?.takeIf { it.isNotBlank() }?.let { Placed(z, box, it) }
            Role.MESSAGE -> Placed(z, box, fill.message?.takeIf { it.isNotBlank() } ?: Fill.DEFAULT_MESSAGE)
            Role.CAPTION -> Placed(z, box, z.text)
            Role.BYLINE -> Placed(z, box, "by Scooch")
            else -> Placed(z, box)
        }
    }

    /**
     * Cover-fit crop: the part of a [srcW]x[srcH] photo to draw into a [dstW]x[dstH] zone, filling it
     * without stretching. [focus] (0..1 each axis) says which part to keep when cropping: [0.5, 0.3]
     * keeps heads near the top of the frame.
     */
    fun coverCrop(srcW: Int, srcH: Int, dstW: Double, dstH: Double, focus: List<Double>? = null): Box {
        val fx = focus?.getOrNull(0) ?: 0.5
        val fy = focus?.getOrNull(1) ?: 0.5
        val scale = max(dstW / srcW, dstH / srcH)
        val cw = min(srcW.toDouble(), dstW / scale)
        val ch = min(srcH.toDouble(), dstH / scale)
        // Centre the crop on the focus point, clamped inside the photo.
        val cx = (fx * srcW - cw / 2).coerceIn(0.0, srcW - cw)
        val cy = (fy * srcH - ch / 2).coerceIn(0.0, srcH - ch)
        return Box(cx, cy, cw, ch)
    }

    /** Contain-fit: where a [srcW]x[srcH] logo sits inside [box], scaled to fit, centred, never stretched. */
    fun containFit(srcW: Int, srcH: Int, box: Box): Box {
        val scale = min(box.w / srcW, box.h / srcH)
        val w = srcW * scale
        val h = srcH * scale
        return Box(box.x + (box.w - w) / 2, box.y + (box.h - h) / 2, w, h)
    }

    /** Problems with a template, empty if it is printable. Run on load and in the portal editor (Stage 6). */
    fun validate(t: Template): List<String> {
        val out = mutableListOf<String>()
        for ((key, f) in t.formats) {
            val where = "${t.template}/$key"
            f.repeatAt.forEach { off ->
                if (off.x < 0 || off.y < 0 || off.x + f.piece.w > t.sheet.w || off.y + f.piece.h > t.sheet.h)
                    out += "$where: piece at (${off.x},${off.y}) runs off the sheet"
            }
            val ids = f.zones.groupBy { it.id }.filterValues { it.size > 1 }.keys
            if (ids.isNotEmpty()) out += "$where: duplicate zone ids $ids"

            val poses = f.zones.filter { it.role == Role.PHOTO }.map { it.pose }
            if (null in poses) out += "$where: photo zone without a pose"
            val n = poses.filterNotNull()
            if (n.sorted() != (1..n.size).toList()) out += "$where: poses must be 1..N once each, got $n"

            if (f.zones.count { it.role == Role.QR } != 1) out += "$where: needs exactly one qr zone"

            for (z in f.zones) {
                if (z.w <= 0 || z.h <= 0) out += "$where/${z.id}: empty size"
                if (z.x < 0 || z.y < 0 || z.right > f.piece.w || z.bottom > f.piece.h)
                    out += "$where/${z.id}: outside the piece"
                if (z.role !in Role.FULL_BLEED && z.role != Role.PANEL) {
                    val s = t.safe
                    if (z.x < s || z.y < s || z.right > f.piece.w - s || z.bottom > f.piece.h - s)
                        out += "$where/${z.id}: inside the ${s}px safe margin"
                }
                if (z.role == Role.QR) {
                    if (z.w != z.h) out += "$where/${z.id}: qr must be square"
                    if ((z.quiet ?: 0) * 2 >= z.w) out += "$where/${z.id}: qr quiet zone leaves no code"
                }
                val r = z.r
                if (max(r.tl + r.tr, r.bl + r.br) > z.w || max(r.tl + r.bl, r.tr + r.br) > z.h)
                    out += "$where/${z.id}: corner radii bigger than the zone"
            }
        }
        return out
    }

    /** Pixels for a print size at a dpi, e.g. 4in at 300 dpi = 1200. */
    fun px(inches: Double, dpi: Int = 300) = (inches * dpi).roundToInt()
}
