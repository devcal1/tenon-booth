package au.tenon.booth.hw

import java.io.File

/*
 * The booth's hardware, behind small interfaces so the engine can run with fakes on a PC, in tests,
 * and on the tablet before the real parts are wired up:
 *   camera  -> CameraX front camera (Stage 2, needs the tablet)
 *   payment -> card reader (Stage 5; provider still to be chosen)
 *   printer -> print agent on the Pi (AgentPrinter, Stage 3)
 *   lights  -> cabinet LEDs (hook only for now)
 */

interface Camera {
    /** Take one still and write it as a JPEG to [out]. Throws if the camera fails. */
    suspend fun capture(out: File)
}

sealed interface PaymentResult {
    data object Approved : PaymentResult
    data class Declined(val reason: String) : PaymentResult
}

interface PaymentTerminal {
    /** Ask for a card tap for [cents]. Cancelled by cancelling the calling coroutine. */
    suspend fun charge(cents: Int): PaymentResult
    suspend fun refund(sessionId: String?, cents: Int)
}

/** Printer health as the attract and choose screens need it. */
enum class PrinterHealth { Ready, OutOfMedia, Fault, Offline }

interface Printer {
    /**
     * Print [copies] of [sheet] using [printMode] ("4x6" or "4x6-div2").
     * Returns how many copies came out; fewer than [copies] means it stopped (out of media, fault).
     */
    suspend fun print(sheet: File, printMode: String, copies: Int): Int
    suspend fun health(): PrinterHealth

    /** Why the last print stopped short (out of paper, door open, agent unreachable), if known. */
    val lastProblem: String? get() = null
}

interface Lights {
    fun set(on: Boolean)
}

class Hardware(
    val camera: Camera,
    val payment: PaymentTerminal,
    val printer: Printer,
    val lights: Lights,
)
