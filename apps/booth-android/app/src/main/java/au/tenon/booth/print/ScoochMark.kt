package au.tenon.booth.print

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/**
 * The Scooch mark (three heads in an arch) from the approved brand page, drawn from its 64x72 SVG.
 * Used as the logo when the booth runs in Scooch house style.
 */
object ScoochMark {
    const val PINK = 0xFFFF3D7F.toInt()
    const val LIME = 0xFFC8F542.toInt()
    const val NIGHT = 0xFF15121F.toInt()

    fun draw(c: Canvas, x: Float, y: Float, height: Float, arch: Int = PINK, accent: Int = LIME, knock: Int = NIGHT) {
        val s = height / 72f
        c.save(); c.translate(x, y); c.scale(s, s)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val path = Path().apply {
            moveTo(6f, 70f); lineTo(6f, 32f)
            arcTo(RectF(6f, 6f, 58f, 58f), 180f, 180f)
            lineTo(58f, 70f); close()
        }
        p.color = arch; c.drawPath(path, p)
        p.color = knock; c.drawCircle(20f, 54f, 11f, p); c.drawCircle(44f, 54f, 11f, p)
        p.color = accent; c.drawCircle(32f, 41f, 11f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 3.5f; p.color = arch; c.drawCircle(32f, 41f, 11f, p)
        c.restore()
    }

    fun bitmap(height: Int, knock: Int = 0xFFFFFFFF.toInt()): Bitmap {
        val w = (height * 64f / 72f).toInt()
        return Bitmap.createBitmap(w, height, Bitmap.Config.ARGB_8888).also { draw(Canvas(it), 0f, 0f, height.toFloat(), knock = knock) }
    }
}
