package au.tenon.booth.engine

import au.tenon.booth.core.flow.BoothMode
import au.tenon.booth.core.flow.Effect
import au.tenon.booth.core.flow.Event
import au.tenon.booth.core.flow.FlowMachine
import au.tenon.booth.core.flow.Session
import au.tenon.booth.core.flow.State
import au.tenon.booth.data.SessionStore
import au.tenon.booth.hw.Hardware
import au.tenon.booth.hw.PaymentResult
import au.tenon.booth.hw.PrinterHealth
import au.tenon.booth.hw.PrinterReport
import au.tenon.booth.hw.staffText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** Makes the print sheet for a session. Returns null for digital-only sessions. */
fun interface Composer {
    suspend fun compose(session: Session): File?
}

/** A problem staff should know about. Held locally until the cloud exists (Stage 4). */
data class Alert(val at: Long, val reason: String, val sessionId: String?)

/**
 * Runs the guest flow: holds the current [State], feeds events into [FlowMachine] and carries out
 * its effects with the hardware, the session store and the composer.
 *
 * Everything runs on [scope]'s dispatcher (the main thread on the tablet), one event at a time,
 * so there are no races between a timer firing and a tap.
 */
class BoothController(
    private val scope: CoroutineScope,
    private val machine: FlowMachine,
    private val hw: Hardware,
    private val store: SessionStore,
    private val composer: Composer,
    private val printMode: (Session) -> String,
    private val now: () -> Long = System::currentTimeMillis,
    /** Usage events for the cloud (type, session id, details). Written to the outbox, sent by CloudSync. */
    private val record: (type: String, sessionId: String?, data: Map<String, Any?>) -> Unit = { _, _, _ -> },
) {
    private val _state = MutableStateFlow(machine.initial())
    val state: StateFlow<State> = _state.asStateFlow()

    private val _alerts = MutableStateFlow<List<Alert>>(emptyList())
    val alerts: StateFlow<List<Alert>> = _alerts.asStateFlow()

    /** Latest composed sheet for the review screen. */
    private val _sheet = MutableStateFlow<File?>(null)
    val sheet: StateFlow<File?> = _sheet.asStateFlow()

    /** Latest printer report, for the operator menu. Null until the first check. */
    private val _printer = MutableStateFlow<PrinterReport?>(null)
    val printer: StateFlow<PrinterReport?> = _printer.asStateFlow()

    private var payment: Job? = null
    /** Sheets that came out per session, for the session record. */
    private val printed = mutableMapOf<String, Int>()

    /** What the booth sells right now (for the heartbeat). */
    val mode get() = machine.mode

    /** On start-up: finish any paid session a power cut or crash interrupted. */
    suspend fun recover() {
        val open = store.unfinished()
        open.drop(1).forEach {
            store.close(it.id, "abandoned")
            alert("unfinished session ${it.id} closed after restart", it.id)
        }
        open.firstOrNull()?.let { apply(machine.recover(it)) }
    }

    fun send(event: Event) {
        val sid = sessionOf(_state.value)?.id
        when (event) {
            is Event.ChooseProduct -> record("session.product_chosen", null, mapOf("product" to event.product.name))
            is Event.SelectFilter -> record("session.look_chosen", sid, mapOf("look" to event.index))
            is Event.Captured -> record("session.pose_captured", sid, mapOf("pose" to event.pose))
            Event.PaymentDeclined -> record("session.payment_declined", null, emptyMap())
            Event.ExtrasApproved -> record("session.extras_paid", sid, emptyMap())
            else -> {}
        }
        apply(machine.reduce(_state.value, event))
    }

    private fun apply(step: au.tenon.booth.core.flow.Step) {
        val before = sessionOf(_state.value)?.id
        _state.value = step.state
        sessionOf(step.state)?.let { s ->
            if (s.id != before) record("session.started", s.id, mapOf("product" to s.product.name, "paidCents" to s.paidCents))
        }
        val refund = step.effects.filterIsInstance<Effect.Refund>().sumOf { it.amountCents }
        for (e in step.effects) run(e, step.state, refund)
    }

    private fun run(e: Effect, next: State, refundInStep: Int) {
        when (e) {
            is Effect.StartTimer -> scope.launch {
                delay(e.timer.millis)
                send(Event.Timeout(e.timer.epoch))
            }

            is Effect.TakePayment -> {
                payment?.cancel()
                payment = scope.launch {
                    val result = try {
                        hw.payment.charge(e.amountCents)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        PaymentResult.Declined(t.message ?: "reader error")
                    }
                    when (result) {
                        PaymentResult.Approved ->
                            send(if (_state.value is State.PayExtras) Event.ExtrasApproved else Event.PaymentApproved)
                        is PaymentResult.Declined -> send(Event.PaymentDeclined)
                    }
                }
            }

            Effect.CancelPayment -> { payment?.cancel(); payment = null }

            is Effect.SaveSession -> scope.launch { store.save(e.session) }

            Effect.LightsUp -> hw.lights.set(true)
            Effect.LightsDown -> hw.lights.set(false)

            is Effect.Capture -> {
                val s = (next as State.Capturing).session
                scope.launch {
                    try {
                        hw.camera.capture(store.photo(s.id, e.pose))
                        send(Event.Captured(e.pose))
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        send(Event.CaptureFailed)
                    }
                }
            }

            is Effect.DiscardPose -> sessionOf(next)?.let {
                store.discard(it.id, e.pose)
                record("session.pose_retaken", it.id, mapOf("pose" to e.pose))
            }

            is Effect.Compose -> scope.launch {
                _sheet.value = null
                _sheet.value = runCatching { composer.compose(e.session) }.getOrNull()
            }

            is Effect.PrintSheets -> scope.launch {
                val printed = try {
                    val sheet = composer.compose(e.session) ?: error("nothing to print")
                    _sheet.value = sheet
                    hw.printer.print(sheet, printMode(e.session), e.sheets)
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    alert("print error: ${t.message}", e.session.id)
                    0
                }
                this@BoothController.printed[e.session.id] = (this@BoothController.printed[e.session.id] ?: 0) + printed
                record("session.printed", e.session.id, mapOf("sheets" to e.sheets, "printed" to printed, "problem" to hw.printer.lastProblem.takeIf { printed < e.sheets }))
                if (printed < e.sheets) hw.printer.lastProblem?.let { alert("printer: ${staffText(it)} ($printed of ${e.sheets} printed)", e.session.id) }
                send(if (printed >= e.sheets) Event.PrintDone else Event.PrintFailed(printed))
                // Don't wait for the next poll: switch to digital only (or warn of low paper) now.
                checkPrinter()
            }

            is Effect.Refund -> scope.launch {
                record("session.refunded", e.sessionId, mapOf("cents" to e.amountCents))
                runCatching { hw.payment.refund(e.sessionId, e.amountCents) }
                    .onFailure { alert("refund of ${e.amountCents}c failed: ${it.message}", e.sessionId) }
            }

            is Effect.OperatorAlert -> alert(e.reason, sessionOf(next)?.id)

            is Effect.CloseSession -> {
                val outcome = when (next) {
                    is State.PrintFailed -> "print_failed"
                    is State.CameraFailed -> "camera_failed"
                    else -> "ok"
                }
                val sheets = printed.remove(e.session.id) ?: 0
                record("session.closed", e.session.id, mapOf(
                    "outcome" to outcome, "product" to e.session.product.name, "look" to e.session.filter, "extraCopies" to e.session.extraCopies,
                    "paidCents" to e.session.paidCents, "extrasPaidCents" to e.session.extrasPaidCents, "sheetsPrinted" to sheets, "refundedCents" to refundInStep,
                ))
                scope.launch { store.save(e.session); store.close(e.session.id, outcome, refundInStep, sheets) }
            }
        }
    }

    fun setMode(mode: BoothMode) = send(Event.ModeChanged(mode))

    /** Re-make the review preview, e.g. after the guest picks another look. */
    fun recompose(session: Session) {
        scope.launch { _sheet.value = runCatching { composer.compose(session) }.getOrNull() ?: _sheet.value }
    }

    /**
     * Poll the printer and switch the booth between Normal and "Digital only today".
     * Card-reader/network health ("Back soon") joins this in Stage 5.
     */
    fun watchPrinter(everyMillis: Long = 15_000): Job = scope.launch {
        while (true) {
            checkPrinter()
            delay(everyMillis)
        }
    }

    /**
     * Check the printer once. Alerts staff only when something changes: it stops (and why), the
     * reason changes, it's ready again, or the roll runs low (once per roll).
     */
    suspend fun checkPrinter() {
        val r = try {
            hw.printer.report()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            PrinterReport(PrinterHealth.Offline, t.message ?: "offline")
        }
        val before = _printer.value
        _printer.value = r
        when {
            !r.ready && (before == null || before.ready || before.problem != r.problem) ->
                alert("printer: ${r.describe()}. Prints paused, booth is digital only", null)
            r.ready && before != null && !before.ready ->
                alert("printer ${r.describe()}. Prints back on", null)
        }
        if (r.ready && r.low && before?.low != true) alert("paper low: ${r.remaining} prints left. Load a new roll soon", null)

        val want = if (r.ready) BoothMode.Normal else BoothMode.DigitalOnlyToday
        if (machine.mode != BoothMode.BackSoon && machine.mode != want) setMode(want)
    }

    private fun alert(reason: String, sessionId: String?) {
        record("booth.alert", sessionId, mapOf("reason" to reason))
        _alerts.value = (_alerts.value + Alert(now(), reason, sessionId)).takeLast(100)
    }

    private fun sessionOf(s: State): Session? = when (s) {
        is State.OnTheHouse -> s.session
        is State.GetReady -> s.session
        is State.Countdown -> s.session
        is State.Capturing -> s.session
        is State.Preview -> s.session
        is State.Review -> s.session
        is State.PayExtras -> s.session
        is State.Printing -> s.session
        is State.ThankYou -> s.session
        is State.PrintFailed -> s.session
        else -> null
    }
}
