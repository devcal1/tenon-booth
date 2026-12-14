package au.tenon.booth.core.template

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive

/*
 * Print template format, shared with the cloud (Stage 4). Seeded from the zone specs approved in
 * review/stage1/templates.html. All sizes are pixels at [Template.dpi] (300), origin top-left of the piece.
 *
 * A template has one or more formats ("twin", "postcard"). A format describes one *piece* (a Twin Card
 * is 1200x900); [Format.repeatAt] places that piece on the 1200x1800 sheet (twice for div2 cutting).
 */

@Serializable
data class Size(val w: Int, val h: Int)

@Serializable
data class Point(val x: Int, val y: Int)

@Serializable
data class Template(
    val template: String,
    val name: String,
    val version: Int,
    val dpi: Int = 300,
    val sheet: Size,
    /** Edge that may be cropped by the printer, px. Art should run into it. */
    val bleed: Int,
    /** Keep text, logos and the QR at least this far inside each piece edge, px. */
    val safe: Int,
    val formats: Map<String, Format>,
) {
    fun format(key: String) = formats[key] ?: error("template $template has no format '$key'")

    companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        fun parse(text: String): Template = json.decodeFromString(serializer(), text)
    }
}

@Serializable
data class Format(
    /** "4x6" or "4x6-div2". Passed to the print agent. */
    val printMode: String,
    val piece: Size,
    val repeatAt: List<Point> = listOf(Point(0, 0)),
    val zones: List<Zone>,
) {
    val poses: Int get() = zones.filter { it.role == Role.PHOTO }.maxOf { it.pose ?: 0 }
}

/** Corner radii, clockwise from top-left. JSON accepts one number or [tl, tr, br, bl]. */
@Serializable(with = RadiiSerializer::class)
data class Radii(val tl: Int, val tr: Int, val br: Int, val bl: Int) {
    val isZero get() = tl == 0 && tr == 0 && br == 0 && bl == 0

    companion object {
        val NONE = Radii(0, 0, 0, 0)
    }
}

object RadiiSerializer : KSerializer<Radii> {
    override val descriptor: SerialDescriptor = JsonElement.serializer().descriptor

    override fun deserialize(decoder: Decoder): Radii {
        val el = (decoder as JsonDecoder).decodeJsonElement()
        return when (el) {
            is JsonPrimitive -> el.int.let { Radii(it, it, it, it) }
            is JsonArray -> {
                require(el.size == 4) { "r needs 4 values, got ${el.size}" }
                val v = el.map { it.jsonPrimitive.int }
                Radii(v[0], v[1], v[2], v[3])
            }
            else -> error("bad r: $el")
        }
    }

    override fun serialize(encoder: Encoder, value: Radii) {
        val out = if (value.tl == value.tr && value.tr == value.br && value.br == value.bl) JsonPrimitive(value.tl)
        else JsonArray(listOf(value.tl, value.tr, value.br, value.bl).map { JsonPrimitive(it) })
        (encoder as JsonEncoder).encodeJsonElement(out)
    }
}

object Role {
    const val BACKGROUND = "background"
    const val PHOTO = "photo"
    const val OVERLAY = "art.overlay"
    const val PANEL = "panel"
    const val RULE = "accent.rule"
    const val QR = "qr"
    const val LOGO = "venue.logo"
    const val NAME = "venue.name"
    const val TAGLINE = "venue.tagline"
    const val EVENT = "venue.event"
    const val MESSAGE = "venue.message"
    const val CAPTION = "system.caption"
    const val BYLINE = "system.byline"

    val TEXT = setOf(NAME, TAGLINE, EVENT, MESSAGE, CAPTION, BYLINE)

    /** Roles that are allowed to run to the piece edge (into the bleed). */
    val FULL_BLEED = setOf(BACKGROUND, OVERLAY)
}

@Serializable
data class Zone(
    val id: String,
    val role: String,
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
    /** Photo zones: which pose (1-based) goes here. */
    val pose: Int? = null,
    val r: Radii = Radii.NONE,
    /** Crop anchor for cover-fit photos, 0..1 in each axis. Default centre. */
    val focus: List<Double>? = null,
    /** Background/panel/rule fill: a venue colour slot ("flood", "mat", "plaque", "accent"). */
    val fill: String? = null,
    val art: String? = null,
    val light: Boolean? = null,
    val fit: String? = null,
    val align: String? = null,
    val lines: Int? = null,
    /** Fixed text (system captions). */
    val text: String? = null,
    /** QR quiet zone, px, inside the zone. */
    val quiet: Int? = null,
    val optional: Boolean = false,
    /** "hidden": leave the zone empty when the venue is white-labelled. */
    val whiteLabel: String? = null,
    val above: String? = null,
    val below: String? = null,
) {
    val right get() = x + w
    val bottom get() = y + h
}
