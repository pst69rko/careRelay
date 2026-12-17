package com.carerelay.common.inbox;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Writes items to the private simulated inbox (F37). The unique (recipient, event key) pair makes every write
 * idempotent, so a retried job can never show the same message twice.
 */
@Component
public class InboxWriter {
    private final JdbcClient jdbc;
    private final java.time.Clock clock;

    public InboxWriter(JdbcClient jdbc, java.time.Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public record Message(String kind, String title, String body, String linkPath) {}

    public boolean write(UUID clinicId, UUID recipientUserId, String eventKey, Message m) {
        return jdbc.sql("""
                INSERT INTO inbox_item (clinic_id, recipient_id, event_key, kind, title, body, link_path, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (recipient_id, event_key) DO NOTHING""")
                .params(clinicId, recipientUserId, eventKey, m.kind(), m.title(), m.body(), m.linkPath(),
                        java.sql.Timestamp.from(clock.instant()))
                .update() == 1;
    }

    /** STAFF_ALERT to every administrator of the clinic. */
    public void staffAlert(UUID clinicId, String eventKey, String title, String body, String linkPath) {
        List<UUID> admins = jdbc.sql("SELECT id FROM user_account WHERE clinic_id = ? AND role = 'ADMIN' AND enabled")
                .param(clinicId).query(UUID.class).list();
        for (UUID admin : admins) {
            write(clinicId, admin, eventKey, new Message("STAFF_ALERT", title, body, linkPath));
        }
    }

    /** The sign-in account behind a patient profile. */
    public UUID userOfPatient(UUID patientId) {
        return jdbc.sql("SELECT user_id FROM patient WHERE id = ?").param(patientId).query(UUID.class).single();
    }
}
