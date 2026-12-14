package au.tenon.booth.print

import android.content.res.AssetManager
import android.graphics.Typeface
import au.tenon.booth.core.template.Role

/** How one text role is set. Sizes are multiples of the zone-height size the renderer starts from. */
data class TextStyle(
    val weight: Int,
    val sizeMult: Float = 1f,
    /** Letter spacing in em. */
    val tracking: Float = 0f,
    val upper: Boolean = false,
    /** Try narrower widths before shrinking (long venue names). */
    val narrow: Boolean = false,
    val alpha: Float = 1f,
)

/**
 * The print typeface: Fredoka (decision 2026-12-15, `review/stage2/fonts.html`, direction A "Squish").
 * One variable font (weight 300–700, width 75–125), bundled in assets with its OFL licence.
 * Letters Fredoka lacks (e.g. ā, Ō) fall back to the system font when drawn.
 */
class PrintType private constructor(private val make: (weight: Int, width: Float) -> Typeface) {
    private val cache = HashMap<Pair<Int, Float>, Typeface>()

    fun typeface(weight: Int, width: Float = 100f): Typeface = synchronized(cache) { cache.getOrPut(weight to width) { make(weight, width) } }

    fun style(role: String, template: String): TextStyle {
        val base = STYLES[role] ?: STYLES.getValue(Role.EVENT)
        return if (template == "gallery") GALLERY[role]?.invoke(base) ?: base else base
    }

    companion object {
        const val FONT = "fonts/Fredoka.ttf"

        /** Widths tried in turn for roles that narrow before shrinking. */
        val WIDTHS = listOf(100f, 87.5f, 75f)

        private val STYLES = mapOf(
            Role.NAME to TextStyle(700, sizeMult = 1.05f, tracking = -0.01f, narrow = true),
            Role.TAGLINE to TextStyle(600, tracking = 0.08f, upper = true),
            Role.EVENT to TextStyle(500),
            Role.MESSAGE to TextStyle(600, tracking = -0.005f, narrow = true),
            Role.CAPTION to TextStyle(600, tracking = 0.01f),
            Role.BYLINE to TextStyle(500, sizeMult = 0.9f, alpha = 0.82f),
        )

        /** Gallery is the quiet template: a lighter, smaller name. */
        private val GALLERY = mapOf<String, (TextStyle) -> TextStyle>(
            Role.NAME to { it.copy(weight = 600, sizeMult = 0.85f) },
        )

        fun fredoka(assets: AssetManager) = PrintType { w, wd ->
            Typeface.Builder(assets, FONT).setFontVariationSettings("'wght' $w, 'wdth' $wd").build()
        }

        /** The system sans, for renders without the app's assets. */
        val system = PrintType { w, _ -> Typeface.create(Typeface.DEFAULT, w.coerceIn(1, 1000), false) }
    }
}
