package com.carerelay.identity;

import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Finds the workspace (clinic) for sign-in and registration. Without an explicit clinicId the default
 * clinic from configuration is used; each demo workspace is its own clinic row (A-09).
 */
@Component
public class ClinicLookup {
    private final JdbcClient jdbc;
    private final CareRelayProperties props;

    public ClinicLookup(JdbcClient jdbc, CareRelayProperties props) {
        this.jdbc = jdbc;
        this.props = props;
    }

    public boolean active(UUID clinicId) {
        return jdbc.sql("SELECT status = 'ACTIVE' FROM clinic WHERE id = ?").param(clinicId).query(Boolean.class).single();
    }

    public UUID resolve(UUID requested) {
        if (requested != null) {
            return jdbc.sql("SELECT id FROM clinic WHERE id = ?").param(requested).query(UUID.class).optional()
                    .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.LOGIN_FAILED,
                            "The sign-in name or password is not correct."));
        }
        return jdbc.sql("SELECT id FROM clinic WHERE name = ? ORDER BY created_at LIMIT 1")
                .param(props.defaultClinicName()).query(UUID.class).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.INTERNAL_ERROR,
                        "The clinic is not set up yet. Start the backend with the demo profile."));
    }
}
