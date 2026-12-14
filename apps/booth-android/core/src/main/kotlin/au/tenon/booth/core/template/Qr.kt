package au.tenon.booth.core.template

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** A QR code as a square grid of modules, no quiet zone (the template's zone supplies it). */
class QrModules(val size: Int, private val bits: BooleanArray) {
    operator fun get(x: Int, y: Int) = bits[y * size + x]
}

object Qr {
    /**
     * Gallery link for a session. The QR is made on the booth from the session id, so it works
     * before the photos have uploaded (the page says "on their way" until they arrive).
     */
    fun galleryUrl(base: String, sessionId: String) = base.trimEnd('/') + "/g/" + sessionId

    /** Medium error correction: survives a little dye-sub softness and scuffing. */
    fun encode(text: String): QrModules {
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 0)
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
        val n = m.width
        return QrModules(n, BooleanArray(n * n) { m[it % n, it / n] })
    }
}
