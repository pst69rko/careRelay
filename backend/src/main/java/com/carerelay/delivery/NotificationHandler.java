package com.carerelay.delivery;

import com.carerelay.common.outbox.JobHandler;
import com.carerelay.common.outbox.OutboxJob;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Delivers patient and staff messages written by the business modules (spec 10.3). Relevance is rechecked at
 * delivery time: a reminder for a visit that was moved or cancelled meanwhile is skipped, never sent.
 */
@Component
class NotificationHandler implements JobHandler {
    private final JdbcClient jdbc;
    private final List<DeliveryChannel> channels;

    NotificationHandler(JdbcClient jdbc, List<DeliveryChannel> channels) {
        this.jdbc = jdbc;
        this.channels = channels;
    }

    @Override
    public Set<String> eventTypes() {
        return Set.of("BOOKING_CONFIRMED", "BOOKING_CANCELLED", "BOOKING_MOVED", "VISIT_REMINDER", "VISIT_COMPLETED", "VISIT_DISRUPTED",
                "OFFER_CLOSED", "CASE_RESOLVED", "PROPOSAL_CREATED");
    }

    @Override
    public Outcome handle(OutboxJob job) {
        UUID check = job.uuid("checkVisitId");
        if (check != null) {
            String status = jdbc.sql("SELECT status FROM appointment WHERE id = ?").param(check).query(String.class)
                    .optional().orElse(null);
            if (!"BOOKED".equals(status)) return Outcome.SKIPPED;
        }
        if ("PROPOSAL_CREATED".equals(job.eventType())) {
            String state = jdbc.sql("SELECT state FROM reservation WHERE id = ?").param(job.aggregateId())
                    .query(String.class).optional().orElse(null);
            if (!"ACTIVE".equals(state)) return Outcome.SKIPPED;
        }
        var message = new DeliveryChannel.Message(job.clinicId(), job.uuid("recipientId"), job.dedupeKey(),
                job.eventType(), job.text("title"), job.text("body"), job.text("link"),
                job.aggregateId());
        for (DeliveryChannel c : channels) {
            if (c.enabled()) c.deliver(message);
        }
        return Outcome.DONE;
    }
}
