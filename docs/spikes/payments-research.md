# Spike: card payments for an unattended booth (Australia)

*Researched December 2026. Prices are AUD and exclude GST unless noted. Check the cited pages again before buying hardware. Preview programmes and fees change often.*

## TL;DR

- **Tap to Pay on the tablet is ruled out for walk-in mode.** Stripe lists Tap to Pay for attended and semi-attended use only ([Stripe support](https://support.stripe.com/questions/using-terminal-in-attended-semi-attended-and-unattended-retail-environments)). Square bans unattended kiosks outright ([Square MP SDK](https://developer.squareup.com/docs/mobile-payments-sdk)). Stripe's Tap to Pay on Android also has no offline mode ([Stripe offline](https://docs.stripe.com/terminal/features/operate-offline/overview.md?reader-type=tap-to-pay)).
- **Primary: Stripe Terminal + a smart reader in the cabinet, with Stripe Connect for venue splits.** Target the Verifone UX700, which is Stripe's only unattended device and is in *private preview* in AU. The S700 (A$449) is a dev/pilot reader only.
- **Fallback: Nayax** (VPOS Touch/Onyx). It's built for unattended vending, has an AU entity, and offers an Android EMV Core SDK. The cost is a second ledger outside Stripe.
- **Surcharging is gone.** Card surcharges on eftpos, Visa and Mastercard ended on 1 Oct 2026 ([RBA FAQ](https://www.rba.gov.au/payments-and-infrastructure/review-of-retail-payments-regulation/2026-03/conclusions-paper/faqs/index.html), [Treasury](https://ministers.treasury.gov.au/ministers/daniel-mulino-2025/media-releases/credit-and-debit-card-surcharges-end-today)). Fees have to be priced into the A$5–15 session.

## Comparison

| | **Stripe Terminal** | **Square** | **Tyro** | **Nayax** | **Adyen** |
|---|---|---|---|---|---|
| **Unattended allowed?** | Only on the **Verifone UX700**: "the only unattended device offered through Terminal" ([support](https://support.stripe.com/questions/using-terminal-in-attended-semi-attended-and-unattended-retail-environments)). AU is **private preview** ([docs](https://docs.stripe.com/terminal/unattended-readers)). S700/WisePOS E/Tap to Pay: attended or semi-attended only. | **No.** Unattended kiosks are "strictly prohibited" ([docs](https://developer.squareup.com/docs/mobile-payments-sdk)). | Kiosk use is listed, but "kiosk deployments need Tyro's approval" ([docs](https://docs.connect.tyro.com/pos/embedded-payments)). Tap to Pay only. | **Yes.** Unattended/vending is its core business ([AU readers](https://www.nayax.com/au-card-reader-solutions/)). | **Yes.** The Castles S1U2 is unattended and outdoor-rated, sold in AU ([device](https://www.adyen.com/en_AU/devices/castles-s1u2)). Tap to Pay kiosk mode targets "semi-unattended" use ([blog](https://www.adyen.com/the-latest/accept-payments-on-kiosks-with-tap-to-pay-on-android)). |
| **Android SDK (Kotlin)** | Mature Terminal Android SDK. Smart readers via LAN SDK or server-driven API ([UX700](https://docs.stripe.com/terminal/payments/setup-reader/ux700)) | Mobile Payments SDK, AU supported | Tap to Pay SDK or app-switch. Partner certification required. Android 12+, GMS. | EMV Core SDK (Android 7+) for kiosk apps ([devzone](https://devzone.nayax.com/docs/integrate-pos-device/emv-core/get-started/emv-core-android-installation)) | POS Mobile SDK / Payments app + Terminal API ([docs](https://docs.adyen.com/point-of-sale/mobile-android/build/tap-to-pay)) |
| **Works in a Device-Owner app?** | Smart reader: yes, it's a separate device. Tap to Pay needs GMS + Play Store, dev options off, no accessibility services or overlays, and takes over the screen ([docs](https://docs.stripe.com/terminal/payments/setup-reader/tap-to-pay?platform=android)) | n/a (not allowed) | Same constraints as any Tap to Pay | Yes, the reader is separate | Yes |
| **Hardware (AUD)** | S700/S710 **A$449**, WisePad 3 **A$89** ([AU pricing](https://stripe.com/au/terminal)). UX700 price comes from sales. | Reader ~A$65 (third-party figure) | None (phone/tablet) | Indicative: A$130 onboarding + A$14.70/mo per device + A$20/mo account ([reseller](https://dipacci.com.au/products/nayax-onyx-contactless-card-reader-suitable-for-dr-coffee)). Device price on quote. | On quote |
| **Mounting** | UX700 is a panel-mount unattended unit (70×107×146 mm, Wi-Fi + **Ethernet**, mains powered). S700 is handheld (dock/hub/stand only). | — | — | Panel-mount readers designed for machine fascias | S1U2 panel-mount |
| **Card-present fees** | 1.65% + A$0.10 domestic; 3.5% + A$0.10 intl; Tap to Pay **+A$0.15**/auth ([AU pricing](https://stripe.com/au/terminal), [Oct-2026 change](https://support.stripe.com/questions/updates-to-card-pricing-in-australia-from-october-2026)). Intl falls to 2.8% + A$0.10 from 1 Apr 2027. | 1.6% flat (accounts from 30 May 2024) ([fees](https://squareup.com/au/en/payments/our-fees)) | 1.4% + A$19–29/mo terminal, or Tap to Pay with no rental ([pricing](https://www.tyro.com/online/eftpos-merchant-fees-australia/)) | Processing deducted from settlement. AU rate on quote. | Interchange++ ([terms](https://www.adyen.com/en_AU/legal/adyen-terms-and-conditions)). Enterprise-oriented. |
| **Offline** | Smart readers store and forward: needs a connection within the last 24 h and the **same LAN**. Limit is US$10k equivalent; you carry decline risk ([docs](https://docs.stripe.com/terminal/features/operate-offline/collect-card-payments.md?terminal-card-present-integration=terminal&reader-type=internet&terminal-sdk-platform=android)). Tap to Pay on Android: **none**. | Some readers only. No unattended use anyway. | Not documented (needs online) | Store and forward on some devices (confirm with AU sales) | Store and forward, enabled by Support. Higher decline risk ([docs](https://docs.adyen.com/point-of-sale/offline-payment)). |
| **Venue revenue split** | **Stripe Connect** destination charges with `application_fee_amount` + `on_behalf_of` ([docs](https://docs.stripe.com/terminal/features/connect)). A$2 per monthly active account + 0.25% + A$0.25 per payout ([pricing](https://stripe.com/au/connect/pricing)). | Limited | None (single merchant) | Pays the operator only. Venue split is done by us. | Adyen for Platforms (enterprise) |
| **Apple/Google Pay, eftpos** | Yes, all three. eftpos via least-cost routing. Contactless co-badged debit defaults to eftpos with `automatic` capture. Don't use `manual` capture: eftpos will decline ([AU regional](https://docs.stripe.com/terminal/payments/regional.md?integration-country=AU)). Note: unattended (UX700) lists only Visa/MC/Amex/Discover today. | Yes | Yes | Yes (Visa/MC/Amex, wallets. Confirm eftpos.) | Yes |

**Small-ticket maths for a A$10 session:**

| Option | Fee on A$10 | Effective rate |
|---|---|---|
| Stripe reader | A$0.265 | 2.65% |
| Stripe Tap to Pay | A$0.415 | 4.15% |
| Square | A$0.16 | 1.6% |
| Tyro | A$0.14 | 1.4%, plus rental |

The fixed A$0.10 makes Stripe the most expensive option at A$5. Ask Stripe for custom pricing once volume exists. Because of the surcharge ban, this cost comes out of the shared revenue.

## Recommendation

**Primary: Stripe Terminal (smart reader) + Stripe Connect.**

1. **Compliance.** It's the only option here that is both unattended-sanctioned and integrates with our own Stripe ledger. Apply now for the AU UX700 unattended private preview ([contact sales](https://stripe.com/contact/sales)). Create an `unattended` Location with `premise_type=on_premise`, since venue staff are nearby.
2. **Revenue split.** Connect handles all three business models:
   - Revenue share: destination charges with an application fee.
   - Outright sale: the buyer's own connected account.
   - Event hire: platform charges.
3. **Free and promo modes.** Host-paid and promo-code sessions skip the reader entirely, so they stay in our app as planned.
4. **Offline.** Put a small travel router in the cabinet so the tablet and reader share a private LAN that survives venue Wi-Fi drops. Smart-reader offline mode needs that LAN plus a connection within the last 24 h. Cap offline exposure with `offlinePaymentAmountsByCurrency` and `REQUIRE_ONLINE` over a threshold.
5. **Development.** Build and test against the Android SDK with a simulated reader, then an S700 (A$449). The integration code is the same for the UX700.

**Fallback: Nayax (VPOS Touch / Onyx + EMV Core SDK).** Use this if Stripe won't admit us to the AU UX700 preview, or the timeline slips. Nayax is purpose-built for unattended machines, has AU billing and support, and its readers mount on fascias. The downsides:
- Settlement goes to us, not split per venue.
- We'd reconcile Nayax reports into our database and pay venues ourselves (manual or by bank transfer).
- Pricing is quote-only.

Adyen's S1U2 is technically strong but enterprise-oriented. Revisit it at fleet scale.

**Not recommended for walk-in mode:**
- **Tap to Pay on the tablet (any provider).** The terms don't allow it, it has no offline mode, and the NFC antenna sits behind the screen inside the cabinet.
- **Square.** Its terms prohibit unattended use.
- **Tyro.** Kiosk use needs Tyro's approval, there's no Connect-style split, and offline isn't documented.

Tap to Pay could still suit staffed **event-hire** mode later.

## Open questions (depend on the exact tablet / hardware)

1. **Tap to Pay eligibility**, only relevant for event-hire. Does the tablet meet all of these?
   - GMS-certified, Play Store present
   - ARM, locked bootloader
   - Hardware keystore (`FEATURE_HARDWARE_KEYSTORE` ≥ 100)
   - Android 13+ with security patches less than 12 months old

   And does Stripe/Tyro list or accept this model ([Stripe device list](https://docs.stripe.com/terminal/payments/setup-reader/tap-to-pay?platform=android))?
2. **NFC antenna.** Where is it on the tablet, and is it reachable through the cabinet bezel in landscape? This only matters if Tap to Pay is ever used.
3. **Kiosk compatibility with Tap to Pay PIN entry.** Do our Device Owner / Lock Task settings use overlays or accessibility services, or block screenshots? Any of these breaks Tap to Pay PIN entry (`TAP_TO_PAY_INSECURE_ENVIRONMENT`).
4. **Network ports.** Does the tablet have USB host / Ethernet? This matters for a USB-connected WisePad 3 (a cheap offline-capable SDK reader, though not unattended-sanctioned) and for wiring the reader and tablet onto one cabinet LAN.
5. **Stripe sales.** Confirm all of the following:
   - UX700 AU preview admission, unit price and lead time
   - Whether eftpos and wallets are enabled for unattended in AU
   - Whether an S700 may be used "semi-attended" in a staffed bar during the pilot (get it in writing)
   - Custom pricing for a sub-A$10 average ticket
