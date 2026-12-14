package au.tenon.booth.core.flow

import au.tenon.booth.core.flow.Effect as E
import au.tenon.booth.core.flow.State as S

/**
 * The guest flow. See Flow.kt for the model and docs/PRODUCT_SPEC.md for the behaviour.
 *
 * Holds only an epoch counter for timers; everything else lives in [State], so the shell can
 * keep the current state wherever it likes (a ViewModel) and tests can drive it step by step.
 */
class FlowMachine(
    private val config: FlowConfig = FlowConfig(),
    private val newSessionId: () -> String,
) {
    private var epoch = 0L

    /** Last booth mode reported by the shell (printer/network health). Survives across sessions. */
    var mode: BoothMode = BoothMode.Normal
        private set
    private val t get() = config.timeouts

    fun initial(mode: BoothMode = BoothMode.Normal): S {
        this.mode = mode
        return S.Attract(mode)
    }

    /** Entering a state with a timer: make the timer and ask the shell to start it. */
    private fun timer(millis: Long) = Timer(++epoch, millis)

    private fun step(state: S, vararg effects: E): Step {
        val start = state.timer?.let { listOf(E.StartTimer(it)) }.orEmpty()
        return Step(state, effects.toList() + start)
    }

    private fun stay(state: S) = Step(state)

    fun reduce(state: S, event: Event): Step {
        // Stale or foreign timeouts are ignored everywhere.
        if (event is Event.Timeout && event.epoch != state.timer?.epoch) return stay(state)
        // Mode changes are remembered in every state, but only change the screen on Attract/Choose.
        if (event is Event.ModeChanged) mode = event.mode

        return when (state) {
            is S.Attract -> when (event) {
                is Event.ModeChanged -> stay(S.Attract(event.mode))
                Event.Tap -> if (state.mode == BoothMode.BackSoon && !config.freeEvent) stay(state)
                    else step(S.Choose(state.mode, timer(t.choose)))
                else -> stay(state)
            }

            is S.Choose -> when (event) {
                is Event.ModeChanged -> when {
                    event.mode == BoothMode.BackSoon && !config.freeEvent -> step(S.Attract(event.mode))
                    else -> stay(state.copy(mode = event.mode))
                }
                is Event.ChooseProduct -> choose(state, event.product)
                Event.Back, is Event.Timeout -> step(S.Attract(state.mode))
                else -> stay(state)
            }

            is S.Pay -> when (event) {
                Event.PaymentApproved -> startSession(state.product, state.amountCents)
                Event.PaymentDeclined -> step(S.Declined(state.product, timer(t.declined)))
                Event.Back -> step(S.Choose(mode, timer(t.choose)), E.CancelPayment)
                is Event.Timeout -> step(S.Attract(mode), E.CancelPayment)
                else -> stay(state)
            }

            is S.Declined -> when (event) {
                Event.TryAgain -> pay(state.product)
                Event.Back -> step(S.Choose(mode, timer(t.choose)))
                is Event.Timeout -> step(S.Attract(mode))
                else -> stay(state)
            }

            is S.OnTheHouse -> when (event) {
                is Event.Timeout, Event.Tap -> step(S.GetReady(state.session, timer(t.getReady)), E.LightsUp)
                else -> stay(state)
            }

            // No Back after payment. Ready!, or the timeout, starts the first countdown.
            is S.GetReady -> when (event) {
                Event.Ready, is Event.Timeout ->
                    step(S.Countdown(state.session, nextPose(state.session), timer(t.firstCountdown)))
                else -> stay(state)
            }

            is S.Countdown -> when (event) {
                is Event.Timeout -> step(S.Capturing(state.session, state.pose), E.Capture(state.pose))
                else -> stay(state)
            }

            is S.Capturing -> when (event) {
                is Event.Captured -> if (event.pose != state.pose) stay(state) else {
                    val s = state.session.copy(captured = state.session.captured + state.pose)
                    step(
                        S.Preview(s, state.pose, canRetake = state.pose !in s.retaken, timer(t.preview)),
                        E.SaveSession(s),
                    )
                }
                Event.CaptureFailed -> cameraFailed(state.session)
                else -> stay(state)
            }

            // Preview auto-continues; it never waits for a tap.
            is S.Preview -> when (event) {
                Event.Retake -> if (!state.canRetake) stay(state) else {
                    val s = state.session.copy(
                        captured = state.session.captured - state.pose,
                        retaken = state.session.retaken + state.pose,
                    )
                    step(S.Countdown(s, state.pose, timer(t.countdown)), E.DiscardPose(state.pose), E.SaveSession(s))
                }
                Event.Keep, is Event.Timeout -> afterPose(state.session)
                else -> stay(state)
            }

            is S.Review -> when (event) {
                Event.Tap -> step(state.copy(timer = timer(t.review)))
                is Event.SelectFilter -> {
                    val f = event.index.coerceIn(0, config.filterCount - 1)
                    val s = state.session.copy(filter = f)
                    step(S.Review(s, timer(t.review)), E.SaveSession(s))
                }
                is Event.Print -> {
                    val extras = if (state.session.product.prints) event.extraCopies.coerceIn(0, config.maxExtraCopies) else 0
                    if (extras == 0) finish(state.session)
                    else {
                        val amount = extras * config.prices.extraCopy
                        if (config.freeEvent) finish(state.session.copy(extraCopies = extras))
                        else step(S.PayExtras(state.session, extras, amount, timer(t.payExtras)), E.TakePayment(amount))
                    }
                }
                // Review timeout prints the paid sheet with the current look (never the extras).
                is Event.Timeout -> finish(state.session)
                else -> stay(state)
            }

            is S.PayExtras -> when (event) {
                Event.ExtrasApproved ->
                    finish(state.session.copy(extraCopies = state.copies, extrasPaidCents = state.amountCents))
                // Declined, skipped or timed out: print the paid sheet only.
                Event.SkipExtras, Event.PaymentDeclined, is Event.Timeout -> {
                    val cancel = if (event == Event.PaymentDeclined) emptyArray() else arrayOf<E>(E.CancelPayment)
                    val next = finish(state.session)
                    next.copy(effects = cancel.toList() + next.effects)
                }
                else -> stay(state)
            }

            is S.Printing -> when (event) {
                Event.PrintDone -> step(S.ThankYou(state.session, timer(t.thankYou)), E.CloseSession(state.session))
                is Event.PrintFailed -> printFailed(state, event.sheetsPrinted)
                else -> stay(state)
            }

            is S.ThankYou -> when (event) {
                Event.Tap, Event.Done, is Event.Timeout -> step(S.Attract(mode))
                else -> stay(state)
            }

            is S.PrintFailed -> when (event) {
                Event.Done, is Event.Timeout -> {
                    if (mode == BoothMode.Normal) mode = BoothMode.DigitalOnlyToday
                    step(S.Attract(mode))
                }
                else -> stay(state)
            }

            is S.CameraFailed -> when (event) {
                Event.Done, is Event.Timeout -> {
                    mode = BoothMode.BackSoon
                    step(S.Attract(mode))
                }
                else -> stay(state)
            }
        }
    }

    /**
     * After a power cut or crash: finish a paid session that hasn't been closed.
     * All poses captured -> compose and print (or thank-you for digital). Otherwise pick up at Get Ready
     * for the next missing pose.
     */
    fun recover(session: Session): Step =
        if (session.captured.size >= session.product.poses) finish(session)
        else step(S.GetReady(session, timer(t.getReady)), E.LightsUp)

    // ---- helpers ----

    private fun choose(state: S.Choose, product: Product): Step {
        if (product.prints && state.mode != BoothMode.Normal) return stay(state)
        return if (config.freeEvent) {
            val s = Session(newSessionId(), product, paidCents = 0)
            step(S.OnTheHouse(s, timer(t.onTheHouse)), E.SaveSession(s))
        } else pay(product)
    }

    private fun pay(product: Product): Step {
        val amount = config.prices.of(product)
        return step(S.Pay(product, amount, timer(t.pay)), E.TakePayment(amount))
    }

    private fun startSession(product: Product, paid: Int): Step {
        val s = Session(newSessionId(), product, paidCents = paid)
        return step(S.GetReady(s, timer(t.getReady)), E.SaveSession(s), E.LightsUp)
    }

    private fun nextPose(s: Session) = (1..s.product.poses).first { it !in s.captured }

    private fun afterPose(s: Session): Step =
        if (s.captured.size < s.product.poses) step(S.Countdown(s, nextPose(s), timer(t.countdown)))
        else step(S.Review(s, timer(t.review)), E.LightsDown, E.Compose(s))

    private fun finish(s: Session): Step =
        if (!s.product.prints) step(S.ThankYou(s, timer(t.thankYou)), E.SaveSession(s), E.CloseSession(s))
        else {
            val sheets = 1 + s.extraCopies
            step(S.Printing(s, sheets), E.SaveSession(s), E.PrintSheets(s, sheets))
        }

    private fun printFailed(state: S.Printing, printed: Int): Step {
        val s = state.session
        val partial = printed >= 1
        val refund = if (partial) {
            val perExtra = if (s.extraCopies > 0) s.extrasPaidCents / s.extraCopies else 0
            (state.sheets - printed).coerceAtLeast(0) * perExtra
        } else s.paidCents + s.extrasPaidCents
        val effects = buildList {
            if (refund > 0) add(E.Refund(s.id, refund))
            add(E.OperatorAlert("print failed after $printed of ${state.sheets} sheets"))
            add(E.CloseSession(s))
        }
        return step(S.PrintFailed(s, refund, partial, timer(t.printFailed)), *effects.toTypedArray())
    }

    private fun cameraFailed(s: Session): Step {
        val refund = s.paidCents
        val effects = buildList {
            if (refund > 0) add(E.Refund(s.id, refund))
            add(E.OperatorAlert("camera failed"))
            add(E.LightsDown)
            add(E.CloseSession(s))
        }
        return step(S.CameraFailed(refund, timer(t.cameraFailed)), *effects.toTypedArray())
    }
}
