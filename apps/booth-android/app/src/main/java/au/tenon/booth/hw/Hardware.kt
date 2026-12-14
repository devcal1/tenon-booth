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

/**
 * What staff need to know about the printer: health, why it isn't ready ([problem] is the agent's
 * code, e.g. out_of_paper, cover_open, offline) and how many prints are left on the roll.
 */
data class PrinterReport(
    val health: PrinterHealth,
    val problem: String? = null,
    val remaining: Int? = null,
    val capacity: Int? = null,
    /** At or below the agent's low-media mark (20 prints by default). */
    val low: Boolean = false,
) {
    val ready get() = health == PrinterHealth.Ready

    /** One line for the operator menu and alerts, e.g. "out of paper" or "ready, 140 of 150 prints left". */
    fun describe(): String = if (ready) {
        "ready" + (remaining?.let { r -> ", $r${capacity?.let { " of $it" } ?: ""} prints left" } ?: "")
    } else staffText(problem ?: health.name.lowercase())
}

/** The agent's problem codes in words staff understand; anything else passes through. */
fun staffText(problem: String): String = when (problem) {
    "out_of_paper" -> "out of paper"
    "out_of_ribbon" -> "out of ribbon"
    "wrong_media" -> "wrong paper loaded"
    "ribbon_error" -> "ribbon problem, reload the ribbon"
    "cover_open" -> "printer door open"
    "no_scrap_box" -> "scrap box missing"
    "paper_jam" -> "paper jam"
    "hardware_fault" -> "printer fault, power cycle it"
    "offline" -> "not answering (check power and cable)"
    "outofmedia" -> "out of paper or ribbon"
    else -> problem
}

interface Printer {
    /**
     * Print [copies] of [sheet] using [printMode] ("4x6" or "4x6-div2").
     * Returns how many copies came out; fewer than [copies] means it stopped (out of media, fault).
     */
    suspend fun print(sheet: File, printMode: String, copies: Int): Int
    suspend fun health(): PrinterHealth

    /** Health plus the reason and media left. Printers that can't tell report health only. */
    suspend fun report(): PrinterReport = PrinterReport(health())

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
