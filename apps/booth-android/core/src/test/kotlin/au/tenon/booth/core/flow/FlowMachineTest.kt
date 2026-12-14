package au.tenon.booth.core.flow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import au.tenon.booth.core.flow.State as S

class FlowMachineTest {

    private class Driver(config: FlowConfig = FlowConfig(), mode: BoothMode = BoothMode.Normal) {
        private var n = 0
        val m = FlowMachine(config) { "s${++n}" }
        var state: S = m.initial(mode)
        val effects = mutableListOf<Effect>()

        fun send(e: Event): S {
            val step = m.reduce(state, e)
            state = step.state
            effects += step.effects
            return state
        }

        fun timeout(): S = send(Event.Timeout(state.timer!!.epoch))

        /** Run a whole capture: every countdown and preview times out. */
        fun captureAll() {
            while (state !is S.Review) {
                when (val s = state) {
                    is S.Countdown -> timeout()
                    is S.Capturing -> send(Event.Captured(s.pose))
                    is S.Preview -> timeout()
                    is S.GetReady -> send(Event.Ready)
                    else -> error("unexpected $s")
                }
            }
        }

        inline fun <reified T : Effect> last(): T = effects.filterIsInstance<T>().last()
    }

    private fun paidTo(product: Product, d: Driver = Driver()): Driver {
        d.send(Event.Tap)
        d.send(Event.ChooseProduct(product))
        d.send(Event.PaymentApproved)
        return d
    }

    @Test fun `happy path Twin Cards ends printing then thank you`() {
        val d = paidTo(Product.TwinCards)
        assertIs<S.GetReady>(d.state)
        assertTrue(d.effects.contains(Effect.LightsUp))
        d.captureAll()
        val review = d.state as S.Review
        assertEquals(setOf(1, 2, 3), review.session.captured)
        assertEquals(500, review.session.paidCents)
        d.send(Event.Print())
        val printing = assertIs<S.Printing>(d.state)
        assertEquals(1, printing.sheets)
        d.send(Event.PrintDone)
        assertIs<S.ThankYou>(d.state)
        d.timeout()
        assertEquals(S.Attract(BoothMode.Normal), d.state)
    }

    @Test fun `postcard and digital take four poses`() {
        for (p in listOf(Product.Postcard, Product.DigitalOnly)) {
            val d = paidTo(p)
            d.captureAll()
            assertEquals(4, (d.state as S.Review).session.captured.size)
        }
    }

    @Test fun `first countdown is 4 s and later ones 5 s`() {
        val d = paidTo(Product.TwinCards)
        d.send(Event.Ready)
        assertEquals(4_000, d.state.timer!!.millis)
        d.timeout(); d.send(Event.Captured(1)); d.timeout()
        assertEquals(5_000, (d.state as S.Countdown).timer.millis)
        assertEquals(2, (d.state as S.Countdown).pose)
    }

    @Test fun `get ready starts the countdown on its own after 30 s`() {
        val d = paidTo(Product.TwinCards)
        assertEquals(30_000, d.state.timer!!.millis)
        d.timeout()
        assertIs<S.Countdown>(d.state)
    }

    @Test fun `no back button after payment`() {
        val d = paidTo(Product.TwinCards)
        val before = d.state
        d.send(Event.Back)
        assertEquals(before, d.state)
        d.send(Event.Ready)
        d.send(Event.Back)
        assertIs<S.Countdown>(d.state)
    }

    @Test fun `one retake per pose`() {
        val d = paidTo(Product.TwinCards)
        d.send(Event.Ready); d.timeout(); d.send(Event.Captured(1))
        assertTrue((d.state as S.Preview).canRetake)
        d.send(Event.Retake)
        val cd = assertIs<S.Countdown>(d.state)
        assertEquals(1, cd.pose)
        assertEquals(5_000, cd.timer.millis)
        assertEquals(Effect.DiscardPose(1), d.effects.filterIsInstance<Effect.DiscardPose>().single())
        d.timeout(); d.send(Event.Captured(1))
        val pv = assertIs<S.Preview>(d.state)
        assertEquals(false, pv.canRetake)
        d.send(Event.Retake)
        assertEquals(pv, d.state)
    }

    @Test fun `stale timeouts are ignored`() {
        val d = paidTo(Product.TwinCards)
        val oldEpoch = d.state.timer!!.epoch
        d.send(Event.Ready)
        val cd = d.state
        d.send(Event.Timeout(oldEpoch))
        assertEquals(cd, d.state)
    }

    @Test fun `review timer restarts on tap and timeout prints current look without extras`() {
        val d = paidTo(Product.TwinCards)
        d.captureAll()
        val first = d.state.timer!!
        d.send(Event.Tap)
        assertTrue(d.state.timer!!.epoch > first.epoch)
        assertEquals(45_000, d.state.timer!!.millis)
        d.send(Event.SelectFilter(2))
        d.timeout()
        val p = assertIs<S.Printing>(d.state)
        assertEquals(2, p.session.filter)
        assertEquals(1, p.sheets)
    }

    @Test fun `extras take a second card tap and are capped at 3`() {
        val d = paidTo(Product.TwinCards)
        d.captureAll()
        d.send(Event.Print(extraCopies = 5))
        val pe = assertIs<S.PayExtras>(d.state)
        assertEquals(3, pe.copies)
        assertEquals(900, pe.amountCents)
        assertEquals(Effect.TakePayment(900), d.last<Effect.TakePayment>())
        d.send(Event.ExtrasApproved)
        assertEquals(4, (d.state as S.Printing).sheets)
    }

    @Test fun `skipping extras prints the paid sheet only`() {
        val d = paidTo(Product.TwinCards)
        d.captureAll()
        d.send(Event.Print(extraCopies = 1))
        d.send(Event.SkipExtras)
        assertEquals(1, (d.state as S.Printing).sheets)
        assertTrue(Effect.CancelPayment in d.effects)
    }

    @Test fun `digital only finishes without printing`() {
        val d = paidTo(Product.DigitalOnly)
        d.captureAll()
        d.send(Event.Print(extraCopies = 2))
        assertIs<S.ThankYou>(d.state)
        assertTrue(d.effects.none { it is Effect.PrintSheets })
    }

    @Test fun `print fails before any sheet - full refund and digital only today`() {
        val d = paidTo(Product.Postcard)
        d.captureAll()
        d.send(Event.Print(extraCopies = 1)); d.send(Event.ExtrasApproved)
        d.send(Event.PrintFailed(sheetsPrinted = 0))
        val f = assertIs<S.PrintFailed>(d.state)
        assertEquals(700 + 300, f.refundedCents)
        assertEquals(false, f.partial)
        d.timeout()
        assertEquals(S.Attract(BoothMode.DigitalOnlyToday), d.state)
    }

    @Test fun `media runs out during extras - refund unprinted extras only`() {
        val d = paidTo(Product.TwinCards)
        d.captureAll()
        d.send(Event.Print(extraCopies = 3)); d.send(Event.ExtrasApproved)
        d.send(Event.PrintFailed(sheetsPrinted = 2))
        val f = assertIs<S.PrintFailed>(d.state)
        assertTrue(f.partial)
        assertEquals(2 * 300, f.refundedCents)
    }

    @Test fun `camera failure refunds and puts the booth on back soon`() {
        val d = paidTo(Product.TwinCards)
        d.send(Event.Ready); d.timeout()
        d.send(Event.CaptureFailed)
        val f = assertIs<S.CameraFailed>(d.state)
        assertEquals(500, f.refundedCents)
        assertEquals(Effect.Refund("s1", 500), d.last<Effect.Refund>())
        d.timeout()
        assertEquals(S.Attract(BoothMode.BackSoon), d.state)
        d.send(Event.Tap)
        assertIs<S.Attract>(d.state)
    }

    @Test fun `declined payment - try again or time out to attract`() {
        val d = Driver()
        d.send(Event.Tap); d.send(Event.ChooseProduct(Product.TwinCards))
        d.send(Event.PaymentDeclined)
        assertIs<S.Declined>(d.state)
        d.send(Event.TryAgain)
        assertIs<S.Pay>(d.state)
        d.send(Event.PaymentDeclined)
        d.timeout()
        assertIs<S.Attract>(d.state)
    }

    @Test fun `pay timeout cancels payment and returns to attract`() {
        val d = Driver()
        d.send(Event.Tap); d.send(Event.ChooseProduct(Product.Postcard))
        assertEquals(60_000, d.state.timer!!.millis)
        d.timeout()
        assertIs<S.Attract>(d.state)
        assertTrue(Effect.CancelPayment in d.effects)
    }

    @Test fun `printer down - print products greyed, digital still sells`() {
        val d = Driver(mode = BoothMode.DigitalOnlyToday)
        d.send(Event.Tap)
        d.send(Event.ChooseProduct(Product.TwinCards))
        assertIs<S.Choose>(d.state)
        d.send(Event.ChooseProduct(Product.DigitalOnly))
        assertEquals(300, (d.state as S.Pay).amountCents)
    }

    @Test fun `back soon blocks start unless free event`() {
        val d = Driver(mode = BoothMode.BackSoon)
        d.send(Event.Tap)
        assertIs<S.Attract>(d.state)
        val free = Driver(FlowConfig(freeEvent = true), mode = BoothMode.BackSoon)
        free.send(Event.Tap)
        assertIs<S.Choose>(free.state)
    }

    @Test fun `free event shows on the house instead of pay`() {
        val d = Driver(FlowConfig(freeEvent = true))
        d.send(Event.Tap); d.send(Event.ChooseProduct(Product.TwinCards))
        val oth = assertIs<S.OnTheHouse>(d.state)
        assertEquals(0, oth.session.paidCents)
        assertTrue(d.effects.none { it is Effect.TakePayment })
        d.timeout()
        assertIs<S.GetReady>(d.state)
    }

    @Test fun `session is saved before capture starts`() {
        val d = paidTo(Product.TwinCards)
        val saveIdx = d.effects.indexOfFirst { it is Effect.SaveSession }
        d.send(Event.Ready); d.timeout()
        val captureIdx = d.effects.indexOfFirst { it is Effect.Capture }
        assertTrue(saveIdx in 0 until captureIdx)
    }

    @Test fun `recovery prints a fully captured session and resumes a partial one`() {
        val m = FlowMachine { "x" }
        val full = Session("a", Product.TwinCards, 500, captured = setOf(1, 2, 3))
        assertIs<S.Printing>(m.recover(full).state)
        val partial = Session("b", Product.TwinCards, 500, captured = setOf(1))
        var st = m.recover(partial).state
        assertIs<S.GetReady>(st)
        st = m.reduce(st, Event.Ready).state
        assertEquals(2, (st as S.Countdown).pose)
    }

    @Test fun `every timed state starts its timer`() {
        val d = paidTo(Product.TwinCards)
        d.captureAll()
        val started = d.effects.filterIsInstance<Effect.StartTimer>().map { it.timer }
        assertTrue(d.state.timer in started)
    }
}

class SessionIdsTest {
    @Test fun `ids are short, valid and different`() {
        val ids = List(1000) { SessionIds.new() }
        assertTrue(ids.all { it.length == 10 && SessionIds.isValid(it) })
        assertEquals(1000, ids.toSet().size)
        assertTrue(!SessionIds.isValid("abc"))
        assertTrue(!SessionIds.isValid("IIIIIIIIII"))   // I/L/O/U excluded
    }
}
