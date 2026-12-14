package au.tenon.booth.core.flow

/*
 * Guest flow for the booth, as approved in docs/PRODUCT_SPEC.md (Stage 1).
 *
 * The machine is a pure function: (State, Event) -> Step(State, effects). It never sleeps or does I/O.
 * The app shell runs the effects (start a timer, take the payment, capture, print...) and feeds the
 * results back in as events.
 *
 * Timers: every state that times out carries a [Timer]. The shell schedules it and, when it fires,
 * sends [Event.Timeout] with the timer's epoch. A timeout whose epoch doesn't match the current
 * state's timer is stale and ignored, so the shell never has to cancel timers precisely.
 */

enum class Product(val poses: Int, val prints: Boolean) {
    TwinCards(poses = 3, prints = true),
    Postcard(poses = 4, prints = true),
    DigitalOnly(poses = 4, prints = false),
}

/** What the booth can sell right now. Shown on Attract and used to grey out options on Choose. */
enum class BoothMode { Normal, DigitalOnlyToday, BackSoon }

/** Prices in cents. Placeholder defaults from the prototype; real prices are per venue. */
data class Prices(
    val twinCards: Int = 500,
    val postcard: Int = 700,
    val digitalOnly: Int = 300,
    val extraCopy: Int = 300,
) {
    fun of(p: Product) = when (p) {
        Product.TwinCards -> twinCards
        Product.Postcard -> postcard
        Product.DigitalOnly -> digitalOnly
    }
}

/** Timeouts in milliseconds. Starting values from the spec; configurable in the operator menu. */
data class Timeouts(
    val choose: Long = 30_000,
    val pay: Long = 60_000,
    val onTheHouse: Long = 4_000,
    val declined: Long = 30_000,
    val getReady: Long = 30_000,
    val firstCountdown: Long = 4_000,
    val countdown: Long = 5_000,
    val preview: Long = 4_000,
    val review: Long = 45_000,
    val payExtras: Long = 20_000,
    val thankYou: Long = 20_000,
    val printFailed: Long = 30_000,
    val cameraFailed: Long = 20_000,
)

data class FlowConfig(
    val prices: Prices = Prices(),
    val timeouts: Timeouts = Timeouts(),
    /** Host-paid event: no payment, a short "On the house" screen instead. */
    val freeEvent: Boolean = false,
    val maxExtraCopies: Int = 3,
    val filterCount: Int = 5,
)

data class Timer(val epoch: Long, val millis: Long)

/** A paid (or free) session, created when payment succeeds. Persisted before capture starts. */
data class Session(
    val id: String,
    val product: Product,
    val paidCents: Int,
    /** Pose numbers (1-based) that have a kept photo. */
    val captured: Set<Int> = emptySet(),
    /** Poses whose one retake has been used. */
    val retaken: Set<Int> = emptySet(),
    val filter: Int = 0,
    val extraCopies: Int = 0,
    val extrasPaidCents: Int = 0,
)

sealed interface State {
    val timer: Timer? get() = null

    data class Attract(val mode: BoothMode) : State
    data class Choose(val mode: BoothMode, override val timer: Timer) : State
    data class Pay(val product: Product, val amountCents: Int, override val timer: Timer) : State
    data class OnTheHouse(val session: Session, override val timer: Timer) : State
    data class Declined(val product: Product, override val timer: Timer) : State
    data class GetReady(val session: Session, override val timer: Timer) : State
    data class Countdown(val session: Session, val pose: Int, override val timer: Timer) : State
    data class Capturing(val session: Session, val pose: Int) : State
    data class Preview(val session: Session, val pose: Int, val canRetake: Boolean, override val timer: Timer) : State
    data class Review(val session: Session, override val timer: Timer) : State
    data class PayExtras(val session: Session, val copies: Int, val amountCents: Int, override val timer: Timer) : State
    data class Printing(val session: Session, val sheets: Int) : State
    data class ThankYou(val session: Session, override val timer: Timer) : State
    data class PrintFailed(val session: Session, val refundedCents: Int, val partial: Boolean, override val timer: Timer) : State
    data class CameraFailed(val refundedCents: Int, override val timer: Timer) : State
}

sealed interface Event {
    /** Any tap on the screen (Attract starts; Review restarts its timer). */
    data object Tap : Event
    data object Back : Event
    data class ChooseProduct(val product: Product) : Event
    data object PaymentApproved : Event
    data object PaymentDeclined : Event
    data object TryAgain : Event
    data object Ready : Event
    data class Timeout(val epoch: Long) : Event
    data class Captured(val pose: Int) : Event
    data object CaptureFailed : Event
    data object Retake : Event
    data object Keep : Event
    data class SelectFilter(val index: Int) : Event
    /** Print / Finish on Review. [extraCopies] > 0 opens a second card tap for the extras. */
    data class Print(val extraCopies: Int = 0) : Event
    data object SkipExtras : Event
    data object ExtrasApproved : Event
    data object PrintDone : Event
    /** Printing stopped after [sheetsPrinted] of the requested sheets. */
    data class PrintFailed(val sheetsPrinted: Int) : Event
    data object Done : Event
    data class ModeChanged(val mode: BoothMode) : Event
}

sealed interface Effect {
    data class StartTimer(val timer: Timer) : Effect
    data class TakePayment(val amountCents: Int) : Effect
    data object CancelPayment : Effect
    /** Write the session to local storage (before capture, and as it changes). */
    data class SaveSession(val session: Session) : Effect
    data object LightsUp : Effect
    data object LightsDown : Effect
    data class Capture(val pose: Int) : Effect
    data class DiscardPose(val pose: Int) : Effect
    data class Compose(val session: Session) : Effect
    data class PrintSheets(val session: Session, val sheets: Int) : Effect
    data class Refund(val sessionId: String?, val amountCents: Int) : Effect
    data class OperatorAlert(val reason: String) : Effect
    data class CloseSession(val session: Session) : Effect
}

data class Step(val state: State, val effects: List<Effect> = emptyList())
