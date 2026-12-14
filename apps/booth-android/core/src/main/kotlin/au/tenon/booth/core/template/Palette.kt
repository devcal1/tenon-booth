package au.tenon.booth.core.template

/**
 * A venue's print colours as 0xAARRGGBB, matching the slots on review/stage1/templates.html.
 * A logo-only venue gets [logoOnly]: white paper, near-black ink, and its accent as the flood.
 */
data class Palette(
    val paper: Long,
    val ink: Long,
    val accent: Long,
    val flood: Long,
    val plaque: Long,
    val plaqueInk: Long,
    val plaqueAccent: Long,
) {
    /** Colour of a fill slot named in a template ("flood", "mat", "plaque", "accent"). */
    fun slot(name: String?): Long = when (name) {
        "flood" -> flood
        "plaque" -> plaque
        "accent" -> accent
        "mat", "paper", null -> paper
        else -> error("unknown fill slot '$name'")
    }

    /** Text colours on a surface: (main ink, accent ink). */
    fun inkOn(surface: String?): Pair<Long, Long> =
        if (surface == "plaque") plaqueInk to plaqueAccent else ink to accent

    companion object {
        fun hex(s: String): Long = 0xFF000000L or s.removePrefix("#").toLong(16)

        fun logoOnly(pick: String) = Palette(
            paper = hex("#ffffff"), ink = hex("#1c1b20"), accent = hex("#5b5963"), flood = hex(pick),
            plaque = hex("#ffffff"), plaqueInk = hex("#1c1b20"), plaqueAccent = hex("#5b5963"),
        )

        /** Scooch house style (the default "full art" pack). */
        val HOUSE = Palette(
            paper = hex("#ffffff"), ink = hex("#15121f"), accent = hex("#e0246a"), flood = hex("#15121f"),
            plaque = hex("#ffffff"), plaqueInk = hex("#15121f"), plaqueAccent = hex("#e0246a"),
        )
    }
}
