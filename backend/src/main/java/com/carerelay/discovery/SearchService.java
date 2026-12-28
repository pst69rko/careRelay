package com.carerelay.discovery;

import com.carerelay.common.error.ApiException;
import com.carerelay.common.time.ClinicTime;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * One search box for a specialty, a clinic or a doctor. PostgreSQL trigrams forgive spelling ("orthopedik"), and the
 * shared specialty list knows other words for the same thing ("bone doctor"). No search engine to run or keep in step.
 */
@Service
class SearchService {
    private final JdbcClient jdbc;
    private final ClinicTime time;

    SearchService(JdbcClient jdbc, ClinicTime time) {
        this.jdbc = jdbc;
        this.time = time;
    }

    /** @param matched what the words matched: DOCTOR, SPECIALTY or CLINIC */
    public record DoctorHit(UUID doctorId, String doctorName, String specialty, UUID clinicId, String clinicName,
                            String clinicKind, String addressLine, String city, String phone, OffsetDateTime nextFreeAt,
                            String matched) {}

    public record ClinicHit(UUID clinicId, String name, String kind, String addressLine, String city, String phone,
                            List<String> specialties, int doctors) {}

    public record Results(List<ClinicHit> clinics, List<DoctorHit> doctors) {}

    /** 0.45 accepts one or two wrong letters in a normal word; 0.6 is PostgreSQL's own default and was too strict. */
    private static final double SIMILAR = 0.45;

    private static final String DOCTORS = """
            SELECT * FROM (
              SELECT d.id, d.display_name AS doctor, s.name AS specialty, c.id AS clinic_id, c.name AS clinic, c.kind,
                c.address_line, c.city, c.phone,
                (SELECT min(x.start_at) FROM slot x WHERE x.doctor_id = d.id AND x.status = 'AVAILABLE' AND x.start_at > :now)
                  AS next_free,
                CASE WHEN :q = '' THEN 1 WHEN position(:q IN lower(d.display_name)) > 0 THEN 1
                     ELSE word_similarity(:q, lower(d.display_name)) END AS by_doctor,
                CASE WHEN :q = '' THEN 0
                     WHEN position(:q IN lower(s.name)) > 0 OR :q = ANY (g.synonyms) THEN 1
                     ELSE COALESCE(GREATEST(word_similarity(:q, lower(s.name)),
                       (SELECT max(similarity(:q, y)) FROM unnest(g.synonyms) y)), 0) END AS by_specialty,
                CASE WHEN :q = '' THEN 0 WHEN position(:q IN lower(c.name)) > 0 THEN 1
                     ELSE word_similarity(:q, lower(c.name)) END AS by_clinic
              FROM doctor d JOIN clinic c ON c.id = d.clinic_id AND c.status = 'ACTIVE'
              LEFT JOIN specialty s ON s.id = d.specialty_id AND s.active LEFT JOIN specialty_catalogue g ON g.id = s.catalogue_id
              WHERE d.active AND (s.id IS NOT NULL OR d.specialty_id IS NULL) AND (CAST(:clinic AS uuid) IS NULL OR c.id = :clinic)
                AND (:city = '' OR lower(c.city) = :city)
                AND EXISTS (SELECT 1 FROM schedule_rule r WHERE r.doctor_id = d.id AND r.active)) hit
            WHERE GREATEST(by_doctor, by_specialty, by_clinic) >= :similar
            ORDER BY GREATEST(by_doctor, by_specialty, by_clinic) DESC, next_free NULLS LAST, doctor, id LIMIT 60""";

    Results search(String q, String city) {
        String words = q == null ? "" : q.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").replaceFirst("^dr\\.? ", "dr ");
        List<DoctorHit> doctors = doctors(words, city, null);
        // a clinic is shown when its own name matched, or for an empty search, all of them
        Map<UUID, ClinicHit> clinics = new LinkedHashMap<>();
        doctors.stream().filter(d -> words.isEmpty() || d.matched().equals("CLINIC"))
                .forEach(d -> clinics.computeIfAbsent(d.clinicId(), this::clinic));
        return new Results(List.copyOf(clinics.values()), doctors);
    }

    public record ClinicPage(ClinicHit clinic, List<DoctorHit> doctors) {}

    ClinicPage page(UUID clinicId) {
        return new ClinicPage(clinic(clinicId), doctors("", null, clinicId));
    }

    private List<DoctorHit> doctors(String q, String city, UUID clinicId) {
        return jdbc.sql(DOCTORS).param("now", Timestamp.from(time.now())).param("q", q).param("clinic", clinicId)
                .param("city", city == null ? "" : city.trim().toLowerCase(Locale.ROOT)).param("similar", SIMILAR)
                .query((rs, n) -> hit(rs)).list();
    }

    private DoctorHit hit(ResultSet rs) throws SQLException {
        double doctor = rs.getDouble("by_doctor");
        double specialty = rs.getDouble("by_specialty");
        double clinic = rs.getDouble("by_clinic");
        String matched = doctor >= specialty && doctor >= clinic ? "DOCTOR" : specialty >= clinic ? "SPECIALTY" : "CLINIC";
        Timestamp next = rs.getTimestamp("next_free");
        return new DoctorHit(rs.getObject("id", UUID.class), rs.getString("doctor"), rs.getString("specialty"),
                rs.getObject("clinic_id", UUID.class), rs.getString("clinic"), rs.getString("kind"),
                rs.getString("address_line"), rs.getString("city"), rs.getString("phone"),
                next == null ? null : time.local(next.toInstant()), matched);
    }

    private ClinicHit clinic(UUID id) {
        return jdbc.sql("""
                SELECT c.id, c.name, c.kind, c.address_line, c.city, c.phone,
                  ARRAY(SELECT DISTINCT s.name FROM specialty s JOIN doctor d ON d.specialty_id = s.id AND d.active
                    WHERE s.clinic_id = c.id AND s.active ORDER BY 1),
                  (SELECT count(*) FROM doctor d WHERE d.clinic_id = c.id AND d.active)
                FROM clinic c WHERE c.id = ? AND c.status = 'ACTIVE'""").param(id)
                .query((rs, n) -> new ClinicHit(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getString(6), List.of((String[]) rs.getArray(7).getArray()),
                        rs.getInt(8))).optional().orElseThrow(ApiException::notFound);
    }

    public record SpecialtyOption(UUID id, String name) {}

    List<SpecialtyOption> specialties() {
        return jdbc.sql("SELECT id, name FROM specialty_catalogue ORDER BY name")
                .query((rs, n) -> new SpecialtyOption(rs.getObject(1, UUID.class), rs.getString(2))).list();
    }

    List<String> cities() {
        return jdbc.sql("SELECT DISTINCT city FROM clinic WHERE status = 'ACTIVE' AND city IS NOT NULL ORDER BY city")
                .query(String.class).list();
    }
}
