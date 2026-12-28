# ADR 0011: WhatsApp behind a port, sent from the outbox, answered through a signed webhook

- Status: Accepted, 2026-12-28

## Context
Patients of a clinic do not need the app any more: they hear about visits on WhatsApp and answer offers there. WhatsApp is an outside service that can be slow, down, or refuse a number. A real account also needs a business check and approved message texts, so the product must be usable before that exists.

## Decision
- **Port and two adapters.** `WhatsAppGateway` has one method, `send`. `SimulatedGateway` shows messages on a phone inside the app; `CloudApiGateway` calls Meta's Cloud API. `WHATSAPP_MODE` picks one at start-up. Booking and the waiting list only know `PatientMessenger`, and an architecture test stops any module from depending on `whatsapp`.
- **Never inside the booking.** The message is an outbox job written with the visit. If WhatsApp is down the visit is still booked, and the job is retried.
- **Two kinds of failure.** "Try later" (timeouts, 5xx, rate limits) is retried, behind short timeouts and a circuit breaker. "Refused" (not on WhatsApp) is an answer: it becomes a call for the clinic to make, with the text to read out. A patient who did not agree to messages gets a call too.
- **Replies.** Meta calls one webhook. The body is trusted only after its HMAC-SHA256 signature is checked on the raw bytes. `whatsapp_inbound` keeps the provider's message id as its primary key, so a reply delivered twice acts once.
- **Buttons, not free text.** Accept and No thanks carry the id of the message they belong to, so an old button can never accept a newer offer. The answer goes through the same `OfferService` as the app. Other text becomes a call-back; STOP ends messages.
- **15 minutes to answer, and quiet hours.** An offer by WhatsApp waits 15 minutes (10 in the app), and none is sent from 21:00 to 08:00 clinic time.

## Consequences
- The whole flow can be tried and tested with no Meta account, using the same texts that would be sent.
- One shared CareRelay number serves all clinics, so every message starts with the clinic's name.
- No message names an illness, a specialty or the reason for the visit.
- Going live needs steps outside the code: see [06-whatsapp-go-live.md](../06-whatsapp-go-live.md).
