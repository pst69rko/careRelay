package com.carerelay.waitlist;

import com.carerelay.common.inbox.InboxWriter;
import com.carerelay.common.messaging.PatientMessenger;
import com.carerelay.common.outbox.JobHandler;
import com.carerelay.common.outbox.OutboxJob;
import com.carerelay.common.time.ClinicTime;
import com.carerelay.waitlist.WaitlistStore.OfferRow;
import java.sql.Timestamp;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Background work owned by the waitlist module, plugged into the outbox dispatcher (Strategy). */
@Component
class RecoveryJobs {

    /** RECOVERY_NEXT: run the engine for one vacancy. */
    @Component
    static class RecoveryNextHandler implements JobHandler {
        private final RecoveryCoordinator coordinator;

        RecoveryNextHandler(RecoveryCoordinator coordinator) {
            this.coordinator = coordinator;
        }

        @Override
        public Set<String> eventTypes() {
            return Set.of("RECOVERY_NEXT");
        }

        @Override
        public Outcome handle(OutboxJob job) {
            var result = coordinator.runNext(job.uuid("vacancyId"));
            return result instanceof RecoveryCoordinator.Outcome.NothingToDo ? Outcome.SKIPPED : Outcome.DONE;
        }
    }

    /**
     * OFFER_CREATED: deliver an offer through its channel (Adapter: WhatsApp, inbox item or staff call task). Relevance
     * recheck: a stale invitation (offer no longer PENDING, or already past its deadline) is never delivered (T08).
     */
    @Component
    static class OfferDeliveryHandler implements JobHandler {
        private final WaitlistStore store;
        private final JdbcClient jdbc;
        private final InboxWriter inbox;
        private final ClinicTime time;
        private final OfferService offers;
        private final PatientMessenger messenger;

        OfferDeliveryHandler(WaitlistStore store, JdbcClient jdbc, InboxWriter inbox, ClinicTime time,
                             OfferService offers, PatientMessenger messenger) {
            this.store = store;
            this.jdbc = jdbc;
            this.inbox = inbox;
            this.time = time;
            this.offers = offers;
            this.messenger = messenger;
        }

        @Override
        public Set<String> eventTypes() {
            return Set.of("OFFER_CREATED");
        }

        @Override
        public Outcome handle(OutboxJob job) {
            OfferRow o = store.offer(job.uuid("offerId")).orElse(null);
            if (o == null || !"PENDING".equals(o.status()) || !time.now().isBefore(o.expiresAt())) return Outcome.SKIPPED;
            record Info(String doctor, java.time.Instant start, String type) {}
            Info info = jdbc.sql("""
                    SELECT d.display_name, s.start_at, w.type FROM offer o JOIN vacancy v ON v.id = o.vacancy_id
                    JOIN slot s ON s.id = v.slot_id JOIN doctor d ON d.id = s.doctor_id
                    JOIN wait_entry w ON w.id = o.wait_entry_id WHERE o.id = ?""").param(o.id())
                    .query((rs, n) -> new Info(rs.getString(1), rs.getTimestamp(2).toInstant(), rs.getString(3)))
                    .single();
            if ("CALL".equals(o.channel())) {
                jdbc.sql("""
                        INSERT INTO call_task (clinic_id, kind, offer_id, patient_id, due_at)
                        VALUES (?, 'OFFER_CALL', ?, ?, ?) ON CONFLICT (offer_id) DO NOTHING""")
                        .params(o.clinicId(), o.id(), o.patientId(), Timestamp.from(o.expiresAt())).update();
            } else {
                if ("WHATSAPP".equals(o.channel())) {
                    if (!messenger.canReach(o.patientId())) { // opted out since joining the list
                        offers.deliveryFailed(o.id());
                        return Outcome.DONE;
                    }
                    messenger.sendOffer(o.clinicId(), o.patientId(), o.id());
                }
                String what = "EARLIER".equals(info.type()) ? "An earlier time" : "A time";
                inbox.write(o.clinicId(), inbox.userOfPatient(o.patientId()), "OFFER_CREATED:" + o.id() + ":1",
                        new InboxWriter.Message("OFFER_CREATED", what + " with " + info.doctor() + " is yours to take",
                                info.doctor() + ", " + time.label(info.start()) + ". Reply by "
                                        + time.label(o.expiresAt()) + ". Doing nothing keeps any booking you have.",
                                "/inbox/offers/" + o.id()));
            }
            return Outcome.DONE;
        }

        /** F38: a failed offer delivery closes the offer as DELIVERY_FAILED and moves to the next person. */
        @Override
        public void onExhausted(OutboxJob job) {
            offers.deliveryFailed(job.uuid("offerId"));
        }
    }
}
