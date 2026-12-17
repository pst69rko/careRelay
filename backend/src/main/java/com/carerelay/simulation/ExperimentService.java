package com.carerelay.simulation;

import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ApiError;
import com.carerelay.common.security.Actor;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Runs the policy simulator and keeps each run (parameters + seeds + results) so it can be reproduced later. */
@Service
public class ExperimentService {
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final PolicySimulator simulator = new PolicySimulator();

    public ExperimentService(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public record Summary(UUID id, Instant createdAt, JsonNode params, JsonNode result) {}

    @Transactional
    public Summary run(Actor actor, PolicySimulator.Params requested) {
        PolicySimulator.Params p = requested == null ? PolicySimulator.Params.defaults() : requested;
        List<ApiError.FieldError> errors = new ArrayList<>();
        if (p.days() < 1 || p.days() > 90) errors.add(new ApiError.FieldError("days", "Use 1 to 90 days."));
        if (p.seeds() < 1 || p.seeds() > 20) errors.add(new ApiError.FieldError("seeds", "Use 1 to 20 seeds."));
        if (p.doctors() < 1 || p.doctors() > 10) errors.add(new ApiError.FieldError("doctors", "Use 1 to 10 doctors."));
        if (p.slotsPerDoctorPerDay() < 1 || p.slotsPerDoctorPerDay() > 24)
            errors.add(new ApiError.FieldError("slotsPerDoctorPerDay", "Use 1 to 24."));
        for (double rate : new double[] {p.cancelRate(), p.acceptRate(), p.showRatePublic(), p.showRateWaitlist(),
                p.publicFillPerHourOfLead()}) {
            if (rate < 0 || rate > 1) {
                errors.add(new ApiError.FieldError("rates", "Rates must be between 0 and 1."));
                break;
            }
        }
        if (!errors.isEmpty()) throw ApiException.invalid(errors);
        PolicySimulator.Result result = simulator.run(p);
        UUID id = jdbc.sql("""
                INSERT INTO experiment (clinic_id, created_by, params, result)
                VALUES (?, ?, CAST(? AS jsonb), CAST(? AS jsonb)) RETURNING id""")
                .params(actor.clinicId(), actor.userId(), json.writeValueAsString(p), json.writeValueAsString(result))
                .query(UUID.class).single();
        return get(actor, id);
    }

    public List<Summary> list(Actor actor) {
        return jdbc.sql("""
                SELECT id, created_at, params::text AS params, result::text AS result FROM experiment
                WHERE clinic_id = ? ORDER BY created_at DESC LIMIT 20""")
                .param(actor.clinicId()).query((rs, i) -> map(rs)).list();
    }

    public Summary get(Actor actor, UUID id) {
        return jdbc.sql("""
                SELECT id, created_at, params::text AS params, result::text AS result FROM experiment
                WHERE clinic_id = ? AND id = ?""")
                .params(actor.clinicId(), id).query((rs, i) -> map(rs)).optional()
                .orElseThrow(ApiException::notFound);
    }

    private Summary map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Summary(rs.getObject("id", UUID.class), rs.getTimestamp("created_at").toInstant(),
                json.readTree(rs.getString("params")), json.readTree(rs.getString("result")));
    }
}
