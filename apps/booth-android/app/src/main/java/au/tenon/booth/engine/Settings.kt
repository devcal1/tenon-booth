package au.tenon.booth.engine

import android.content.Context
import au.tenon.booth.core.flow.Prices
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Booth settings, edited in the operator menu and kept on the tablet. In Stage 4 most of these
 * come from the cloud per venue/event; the operator menu stays as the on-site override.
 */
@Serializable
data class Settings(
    /** Operator menu PIN. Default to be changed at install (provisioning checklist). */
    val pin: String = DEFAULT_PIN,
    val template: String = "door",
    val venueName: String = "Scooch",
    val tagline: String = "Photo booth · Room for one more",
    /** Blank = today's date. */
    val eventLine: String = "",
    val message: String = "",
    val whiteLabel: Boolean = false,
    val freeEvent: Boolean = false,
    val twinCardsCents: Int = 500,
    val postcardCents: Int = 700,
    val digitalCents: Int = 300,
    val extraCopyCents: Int = 300,
    /** Gallery links are <base>/g/<session id>. Real domain decided in Stage 7. */
    val galleryBase: String = "https://scooch.example",
    // Camera (tuned on the tablet under the cabinet light).
    /** Use the tablet's front camera; off = the fake camera (PC, emulator, demos). */
    val realCamera: Boolean = true,
    val exposureSteps: Int = 0,
    val lockAeAwb: Boolean = false,
    val mirrorPrints: Boolean = false,
    // Printer: the print agent on the cabinet's print box (apps/print-agent). Off = the fake printer.
    val usePrintAgent: Boolean = false,
    /** e.g. http://192.168.1.50:8631 */
    val printAgentUrl: String = "",
    val printAgentToken: String = "",
    // Fake hardware switches, for trying the error screens before the real parts exist.
    val fakeDecline: Boolean = false,
    val fakeCameraFail: Boolean = false,
    val fakePrinterDown: Boolean = false,
    val fakeMediaRunsOutAfter: Int = -1,
    /** Speeds up fake payment/printing for demos. */
    val fastDemo: Boolean = true,
) {
    /** Still the PIN published in this public repo. */
    val defaultPin get() = pin == DEFAULT_PIN

    val prices get() = Prices(twinCardsCents, postcardCents, digitalCents, extraCopyCents)
    val cameraTuning get() = au.tenon.booth.hw.CameraTuning(exposureSteps, lockAeAwb, mirrorPrints)

    companion object {
        const val DEFAULT_PIN = "2580"
        fun validPin(p: String) = p.length in 4..8 && p.all(Char::isDigit) && p != DEFAULT_PIN
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        private const val FILE = "booth"
        private const val KEY = "settings"

        fun load(context: Context): Settings =
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)
                ?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() } ?: Settings()

        fun save(context: Context, s: Settings) =
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, json.encodeToString(serializer(), s)).apply()
    }
}
