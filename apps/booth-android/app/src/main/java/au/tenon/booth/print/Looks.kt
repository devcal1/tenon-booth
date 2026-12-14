package au.tenon.booth.print

import android.graphics.ColorMatrix
import kotlin.math.cos
import kotlin.math.sin

/**
 * The guest-selectable looks, from the approved Big Mirror prototype (review/stage1/screens.html).
 * Each is the prototype's CSS filter chain rebuilt as a colour matrix, so the screen preview and the
 * print match. Still to tune on the real front camera under cabinet lighting.
 */
object Looks {
    class Look(val name: String, val matrix: ColorMatrix?)

    val all = listOf(
        Look("Straight up", null),
        Look("Pop", chain(contrast(1.18f), saturate(1.55f))),
        Look("Noir", chain(saturate(0f), contrast(1.22f))),
        Look("Golden", chain(sepia(0.5f), saturate(1.45f), brightness(1.04f))),
        Look("Disco", chain(hueRotate(-40f), saturate(1.8f), contrast(1.05f))),
    )

    operator fun get(i: Int) = all[i.coerceIn(0, all.lastIndex)]

    /** CSS applies filters left to right: each later matrix multiplies on the left. */
    private fun chain(vararg ms: ColorMatrix) = ColorMatrix().apply { ms.forEach { postConcat(it) } }

    private fun contrast(c: Float) = (127.5f * (1 - c)).let { t ->
        ColorMatrix(floatArrayOf(c, 0f, 0f, 0f, t, 0f, c, 0f, 0f, t, 0f, 0f, c, 0f, t, 0f, 0f, 0f, 1f, 0f))
    }

    private fun saturate(s: Float) = ColorMatrix().apply { setSaturation(s) }
    private fun brightness(b: Float) = ColorMatrix().apply { setScale(b, b, b, 1f) }

    private fun sepia(a: Float): ColorMatrix {
        val k = 1 - a
        return ColorMatrix(floatArrayOf(
            0.393f + 0.607f * k, 0.769f - 0.769f * k, 0.189f - 0.189f * k, 0f, 0f,
            0.349f - 0.349f * k, 0.686f + 0.314f * k, 0.168f - 0.168f * k, 0f, 0f,
            0.272f - 0.272f * k, 0.534f - 0.534f * k, 0.131f + 0.869f * k, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ))
    }

    private fun hueRotate(deg: Float): ColorMatrix {
        val r = Math.toRadians(deg.toDouble())
        val c = cos(r).toFloat(); val s = sin(r).toFloat()
        return ColorMatrix(floatArrayOf(
            0.213f + c * 0.787f - s * 0.213f, 0.715f - c * 0.715f - s * 0.715f, 0.072f - c * 0.072f + s * 0.928f, 0f, 0f,
            0.213f - c * 0.213f + s * 0.143f, 0.715f + c * 0.285f + s * 0.140f, 0.072f - c * 0.072f - s * 0.283f, 0f, 0f,
            0.213f - c * 0.213f - s * 0.787f, 0.715f - c * 0.715f + s * 0.715f, 0.072f + c * 0.928f + s * 0.072f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ))
    }
}
