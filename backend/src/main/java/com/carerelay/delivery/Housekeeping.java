package com.carerelay.delivery;

import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.time.ClinicTime;
import java.sql.Timestamp;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Hourly clean-up (spec 10.2): replay records older than 24 h, waiting-list entries past their last day. */
@Component
public class Housekeeping {
    private static final Logger log = LoggerFactory.getLogger(Housekeeping.class);

    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final CareRelayProperties props;

    public Housekeeping(JdbcClient jdbc, ClinicTime time, CareRelayProperties props) {
        this.jdbc = jdbc;
        this.time = time;
        this.props = props;
    }

    @Scheduled(cron = "0 5 * * * *", zone = "Asia/Kolkata")
    public void tick() {
        if (props.workersEnabled()) run();
    }

    @Transactional
    public void run() {
        Timestamp now = Timestamp.from(time.now());
        int replays = jdbc.sql("DELETE FROM request_result WHERE expires_at < ?").param(now).update();
        int entries = jdbc.sql("""
                UPDATE wait_entry SET status = 'EXPIRED', closed_at = ?, version = version + 1, updated_at = now()
                WHERE status = 'ACTIVE' AND range_to < ?""").params(now, time.today()).update();
        if (replays + entries > 0) log.info("Housekeeping: {} replay records removed, {} entries expired", replays, entries);
    }
}
