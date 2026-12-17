package com.carerelay.booking;

import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.time.ClinicTime;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Worker (spec 10.2): every 5 seconds, close ACTIVE reservations whose deadline has passed. Holds go first (a
 * restart should free public capacity quickly). Each reservation closes in its own short transaction, locking
 * slot then reservation in the global order. The booking service never relies on this worker for correctness: it
 * re-checks the deadline under lock, so a slow worker can never let a late reply through.
 */
@Component
public class ReservationExpirer {
    private static final Logger log = LoggerFactory.getLogger(ReservationExpirer.class);

    private final JdbcClient jdbc;
    private final BookingService booking;
    private final TransactionTemplate tx;
    private final ClinicTime time;
    private final CareRelayProperties props;

    public ReservationExpirer(JdbcClient jdbc, BookingService booking, TransactionTemplate tx, ClinicTime time,
                              CareRelayProperties props) {
        this.jdbc = jdbc;
        this.booking = booking;
        this.tx = tx;
        this.time = time;
        this.props = props;
    }

    @Scheduled(fixedDelay = 5000, initialDelay = 5000)
    public void tick() {
        if (props.workersEnabled()) expireDue();
    }

    /** @return how many reservations were closed */
    public int expireDue() {
        List<UUID> due = jdbc.sql("""
                SELECT id FROM reservation WHERE state = 'ACTIVE' AND expires_at <= ?
                ORDER BY CASE kind WHEN 'HOLD' THEN 0 ELSE 1 END, expires_at LIMIT 200""")
                .param(Timestamp.from(time.now())).query(UUID.class).list();
        int closed = 0;
        for (UUID id : due) {
            try {
                Boolean done = tx.execute(s -> booking.close(id, "EXPIRED", null, "DEADLINE_PASSED"));
                if (Boolean.TRUE.equals(done)) closed++;
            } catch (RuntimeException e) {
                log.warn("Could not expire reservation {}: {}", id, e.toString());
            }
        }
        return closed;
    }
}
