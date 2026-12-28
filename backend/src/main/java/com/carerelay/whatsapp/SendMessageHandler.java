package com.carerelay.whatsapp;

import com.carerelay.common.messaging.PhoneNumber;
import com.carerelay.common.outbox.JobHandler;
import com.carerelay.common.outbox.OutboxJob;
import com.carerelay.common.time.ClinicTime;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** WHATSAPP_SEND: hands one queued message to the provider. Delivery is at least once, like every outbox. */
@Component
class SendMessageHandler implements JobHandler {
    /** A confirmation is still useful half an hour later; an offer with a 15-minute deadline is not. */
    private static final List<Duration> PATIENT_RETRIES = List.of(Duration.ofSeconds(15), Duration.ofMinutes(1),
            Duration.ofMinutes(5), Duration.ofMinutes(25));

    private final JdbcClient jdbc;
    private final WhatsAppGateway gateway;
    private final MessageStatus status;
    private final ClinicTime time;

    SendMessageHandler(JdbcClient jdbc, WhatsAppGateway gateway, MessageStatus status, ClinicTime time) {
        this.jdbc = jdbc;
        this.gateway = gateway;
        this.status = status;
        this.time = time;
    }

    @Override
    public Set<String> eventTypes() {
        return Set.of("WHATSAPP_SEND");
    }

    @Override
    public List<Duration> retries(OutboxJob job, List<Duration> standard) {
        return job.payload().path("offer").asBoolean() ? standard : PATIENT_RETRIES;
    }

    @Override
    public Outcome handle(OutboxJob job) {
        record Row(String number, String template, String[] params, String body, boolean stale) {}
        Row m = jdbc.sql("""
                SELECT m.to_number, m.template, m.params, m.body,
                  c.status <> 'ACTIVE' OR (m.template = 'TIME_OFFERED' AND (o.status <> 'PENDING' OR o.expires_at <= ?))
                    OR (m.template = 'NEW_TIME_SUGGESTED' AND r.state <> 'ACTIVE')
                FROM whatsapp_message m JOIN clinic c ON c.id = m.clinic_id LEFT JOIN offer o ON o.id = m.offer_id
                LEFT JOIN reservation r ON r.id = m.proposal_id
                WHERE m.id = ? AND m.status = 'QUEUED' FOR UPDATE OF m""")
                .params(Timestamp.from(time.now()), job.aggregateId())
                .query((rs, n) -> new Row(rs.getString(1), rs.getString(2), (String[]) rs.getArray(3).getArray(),
                        rs.getString(4), rs.getBoolean(5)))
                .optional().orElse(null);
        if (m == null) return Outcome.SKIPPED;
        if (m.stale()) {
            status.skipped(job.aggregateId());
            return Outcome.SKIPPED;
        }
        var result = gateway.send(new WhatsAppGateway.Outgoing(job.aggregateId(), new PhoneNumber(m.number()),
                m.template() == null ? null : MessageTemplate.valueOf(m.template()), List.of(m.params()), m.body()));
        switch (result) {
            case WhatsAppGateway.Result.Accepted a -> status.accepted(job.aggregateId(), a.providerId(), a.delivered());
            case WhatsAppGateway.Result.Refused r -> status.failed(job.aggregateId(), r.reason());
        }
        return Outcome.DONE;
    }

    @Override
    public void onExhausted(OutboxJob job) {
        status.failed(job.aggregateId(), "WhatsApp could not be reached");
    }
}
