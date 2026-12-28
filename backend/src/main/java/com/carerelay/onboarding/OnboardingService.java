package com.carerelay.onboarding;

import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.messaging.PhoneNumber;
import com.carerelay.common.security.Actor;
import com.carerelay.common.security.Role;
import com.carerelay.common.time.ClinicTime;
import com.carerelay.identity.AccountService;
import com.carerelay.identity.SignInService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * A clinic asks to join; the platform administrator decides. The applicant has no account yet, so a private link stands
 * in for one: 256 random bits, shown once, stored only as a hash, ended by setting the password.
 */
@Service
@Transactional
public class OnboardingService {
    private static final Duration LINK_LIFE = Duration.ofDays(30);

    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final CareRelayProperties props;
    private final AccountService accounts;
    private final SignInService signIn;
    private final DecisionEventWriter audit;
    private final JsonMapper json;
    private final SecureRandom random = new SecureRandom();

    OnboardingService(JdbcClient jdbc, ClinicTime time, CareRelayProperties props, AccountService accounts,
                      SignInService signIn, DecisionEventWriter audit, JsonMapper json) {
        this.jdbc = jdbc;
        this.time = time;
        this.props = props;
        this.accounts = accounts;
        this.signIn = signIn;
        this.audit = audit;
        this.json = json;
    }

    /** One doctor who works there. The specialty is one of the place's own, or null where it has none. */
    public record DoctorLine(String name, String registrationNumber, UUID specialtyId) {}

    public record Form(String kind, String name, String registrationNumber, String addressLine, String city, String phone,
                       List<UUID> specialtyIds, List<DoctorLine> doctors, String adminName, String adminEmail, String adminWhatsapp) {}

    public record Submitted(UUID id, String token) {}

    /** What the applicant sees on the private page. */
    public record StatusView(RequestState status, String note, Form form, List<String> specialties, boolean passwordSet,
                             OffsetDateTime submittedAt) {}

    /** @param warnings reasons to look twice: an existing clinic or account with the same details */
    public record RequestView(UUID id, RequestState status, String note, Form form, List<String> specialties,
                              boolean passwordSet, OffsetDateTime submittedAt, OffsetDateTime decidedAt, int version,
                              UUID clinicId, List<String> warnings) {}

    // ---- the applicant ----------------------------------------------------------------------------------------

    public Submitted submit(Form raw) {
        Form f = clean(raw);
        String token = newToken();
        Timestamp now = Timestamp.from(time.now());
        UUID id;
        try {
            id = jdbc.sql("""
                    INSERT INTO clinic_request (kind, name, registration_number, address_line, city, phone, specialty_ids,
                      doctors, admin_name, admin_email, admin_whatsapp, link_hash, link_expires_at, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?, ?, ?) RETURNING id""")
                    .params(f.kind(), f.name(), f.registrationNumber(), f.addressLine(), f.city(), f.phone(),
                            f.specialtyIds().toArray(UUID[]::new), json.writeValueAsString(f.doctors()), f.adminName(), f.adminEmail(), f.adminWhatsapp(),
                            hash(token), Timestamp.from(time.now().plus(LINK_LIFE)), now, now)
                    .query(UUID.class).single();
        } catch (DuplicateKeyException e) {
            throw alreadyOpen();
        }
        event(null, id, null, "CLINIC_REQUESTED", null, RequestState.PENDING, null);
        return new Submitted(id, token);
    }

    @Transactional(readOnly = true)
    public StatusView byLink(String token) {
        Row r = rowByLink(token, false);
        return new StatusView(r.status(), r.note(), r.form(), names(r.form().specialtyIds()), r.passwordSet(),
                time.local(r.created()));
    }

    public StatusView resubmit(String token, Form raw) {
        Row r = rowByLink(token, true);
        RequestState next = r.status().resubmit();
        Form f = clean(raw);
        try {
            jdbc.sql("""
                    UPDATE clinic_request SET kind = ?, name = ?, registration_number = ?, address_line = ?, city = ?,
                      phone = ?, specialty_ids = ?, doctors = CAST(? AS jsonb), admin_name = ?, admin_email = ?, admin_whatsapp = ?, status = ?,
                      link_expires_at = ?, version = version + 1, updated_at = ? WHERE id = ?""")
                    .params(f.kind(), f.name(), f.registrationNumber(), f.addressLine(), f.city(), f.phone(),
                            f.specialtyIds().toArray(UUID[]::new), json.writeValueAsString(f.doctors()), f.adminName(), f.adminEmail(), f.adminWhatsapp(),
                            next.name(), Timestamp.from(time.now().plus(LINK_LIFE)), Timestamp.from(time.now()), r.id())
                    .update();
        } catch (DuplicateKeyException e) {
            throw alreadyOpen();
        }
        event(null, r.id(), null, "CLINIC_REQUEST_RESUBMITTED", r.status(), next, null);
        return byLink(token);
    }

    /** After approval the administrator chooses a password here. The link works once for this. */
    public Map<String, String> setPassword(String token, String password) {
        Row r = rowByLink(token, true);
        if (r.status() != RequestState.APPROVED || r.passwordSet()) throw linkEnded();
        accounts.setPassword(r.adminUserId(), password);
        jdbc.sql("UPDATE clinic_request SET password_set_at = ?, updated_at = ? WHERE id = ?")
                .params(Timestamp.from(time.now()), Timestamp.from(time.now()), r.id()).update();
        event(r.adminUserId(), r.id(), r.clinicId(), "ADMIN_PASSWORD_SET", null, null, null);
        return Map.of("email", r.form().adminEmail());
    }

    // ---- the platform administrator -----------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<RequestView> list(RequestState status) {
        return jdbc.sql(SELECT + (status == null ? "" : " WHERE status = '" + status + "'")
                + " ORDER BY (status = 'PENDING') DESC, created_at DESC LIMIT 200").query((rs, n) -> row(rs)).list()
                .stream().map(r -> view(r, false)).toList();
    }

    @Transactional(readOnly = true)
    public RequestView get(UUID id) {
        return view(find(id, false), true);
    }

    public enum Decision { APPROVE, REJECT, ASK }

    public RequestView decide(Actor actor, UUID id, Decision decision, String note, int version) {
        Row r = find(id, true);
        if (r.version() != version) {
            throw new ApiException(HttpStatus.PRECONDITION_FAILED, ErrorCode.STALE_VERSION,
                    "The clinic changed this request in the meantime. Reload and read it again.", null, "REFRESH", null);
        }
        RequestState next = switch (decision) {
            case APPROVE -> r.status().approve();
            case REJECT -> r.status().reject();
            case ASK -> r.status().ask();
        };
        if (decision != Decision.APPROVE && (note == null || note.isBlank())) {
            throw ApiException.invalid("note", "tell the clinic why");
        }
        UUID clinicId = null;
        UUID adminId = null;
        if (next == RequestState.APPROVED) {
            clinicId = createClinic(r.form());
            adminId = accounts.createStaff(clinicId, r.form().adminEmail(), r.form().adminName(), Role.ADMIN);
        }
        jdbc.sql("""
                UPDATE clinic_request SET status = ?, decision_note = ?, decided_by = ?, decided_at = ?, clinic_id = ?,
                  admin_user_id = ?, link_expires_at = ?, version = version + 1, updated_at = ? WHERE id = ?""")
                .params(next.name(), note == null || note.isBlank() ? null : note.trim(), actor.userId(),
                        Timestamp.from(time.now()), clinicId, adminId, Timestamp.from(time.now().plus(LINK_LIFE)),
                        Timestamp.from(time.now()), id).update();
        event(actor.userId(), id, clinicId, "CLINIC_REQUEST_" + next, r.status(), next, null);
        return get(id);
    }

    private UUID createClinic(Form f) {
        UUID clinic = jdbc.sql("""
                INSERT INTO clinic (name, time_zone, kind, registration_number, address_line, city, phone)
                VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id""")
                .params(f.name(), props.clinicZone().getId(), f.kind(), f.registrationNumber(), f.addressLine(), f.city(),
                        f.phone()).query(UUID.class).single();
        jdbc.sql("INSERT INTO location (clinic_id, name, address_line) VALUES (?, ?, ?)")
                .params(clinic, f.name(), f.addressLine() + ", " + f.city()).update();
        jdbc.sql("""
                INSERT INTO specialty (clinic_id, name, catalogue_id)
                SELECT ?, name, id FROM specialty_catalogue WHERE id = ANY (?)""")
                .params(clinic, f.specialtyIds().toArray(UUID[]::new)).update();
        addDoctors(clinic, f);
        return clinic;
    }

    /** The doctors from the request exist from the first day; the administrator gives them hours, and a sign-in if wanted. */
    private void addDoctors(UUID clinic, Form f) {
        for (DoctorLine d : f.doctors()) {
            jdbc.sql("""
                    INSERT INTO doctor (clinic_id, specialty_id, default_location_id, display_name, registration_number)
                    VALUES (:clinic, (SELECT id FROM specialty WHERE clinic_id = :clinic AND catalogue_id = CAST(:specialty AS uuid)),
                      (SELECT id FROM location WHERE clinic_id = :clinic), :name, :number)""")
                    .param("clinic", clinic).param("specialty", d.specialtyId()).param("name", d.name())
                    .param("number", d.registrationNumber()).update();
        }
    }

    /** For a lost or expired link, and for a forgotten administrator password. The old link stops working. */
    public Submitted newLink(Actor actor, UUID id) {
        Row r = find(id, true);
        String token = newToken();
        jdbc.sql("UPDATE clinic_request SET link_hash = ?, link_expires_at = ?, password_set_at = NULL, updated_at = ? "
                + "WHERE id = ?").params(hash(token), Timestamp.from(time.now().plus(LINK_LIFE)),
                Timestamp.from(time.now()), id).update();
        event(actor.userId(), id, r.clinicId(), "LINK_REPLACED", null, null, null);
        return new Submitted(id, token);
    }

    public record ClinicView(UUID id, String name, String kind, String status, String city, String registrationNumber,
                             String phone, int doctors, int visitsThisMonth) {}

    /** Counts only: the platform administrator never sees a clinic's patients. */
    @Transactional(readOnly = true)
    public List<ClinicView> clinics() {
        return jdbc.sql("""
                SELECT c.id, c.name, c.kind, c.status, c.city, c.registration_number, c.phone,
                  (SELECT count(*) FROM doctor d WHERE d.clinic_id = c.id AND d.active),
                  (SELECT count(*) FROM appointment a WHERE a.clinic_id = c.id AND a.start_at >= ? AND a.start_at < ?
                     AND a.status IN ('BOOKED','CHECKED_IN','IN_PROGRESS','COMPLETED'))
                FROM clinic c ORDER BY lower(c.name), c.id LIMIT 500""")
                .params(Timestamp.from(time.startOfDay(time.today().withDayOfMonth(1))),
                        Timestamp.from(time.startOfDay(time.today().withDayOfMonth(1).plusMonths(1))))
                .query((rs, n) -> new ClinicView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getInt(8), rs.getInt(9)))
                .list();
    }

    /** A suspended clinic disappears from search, its staff are signed out and nothing is sent. No data is deleted. */
    public void setActive(Actor actor, UUID clinicId, boolean active) {
        String to = active ? "ACTIVE" : "SUSPENDED";
        int changed = jdbc.sql("UPDATE clinic SET status = ?, version = version + 1, updated_at = now() "
                + "WHERE id = ? AND status <> ?").params(to, clinicId, to).update();
        if (changed == 0) {
            if (jdbc.sql("SELECT count(*) FROM clinic WHERE id = ?").param(clinicId).query(Long.class).single() == 0) {
                throw ApiException.notFound();
            }
            return;
        }
        if (!active) signIn.endSessionsOf(clinicId);
        audit.write(new DecisionEventWriter.Event(clinicId, actor.userId(), null, "CLINIC", clinicId,
                "CLINIC_" + to, active ? "SUSPENDED" : "ACTIVE", to, null, Map.of()));
    }

    // ---- helpers ----------------------------------------------------------------------------------------------

    private record Row(UUID id, RequestState status, String note, Form form, boolean passwordSet, Instant created,
                       Instant decided, Instant linkExpires, int version, UUID clinicId, UUID adminUserId) {}

    private static final String SELECT = """
            SELECT id, status, decision_note, kind, name, registration_number, address_line, city, phone, specialty_ids,
              admin_name, admin_email, admin_whatsapp, password_set_at, created_at, decided_at, link_expires_at, version,
              clinic_id, admin_user_id, doctors::text FROM clinic_request""";

    private Row row(java.sql.ResultSet rs) throws java.sql.SQLException {
        Form f = new Form(rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8),
                rs.getString(9), List.of((UUID[]) rs.getArray(10).getArray()),
                List.of(json.readValue(rs.getString(21), DoctorLine[].class)), rs.getString(11), rs.getString(12),
                rs.getString(13));
        return new Row(rs.getObject(1, UUID.class), RequestState.valueOf(rs.getString(2)), rs.getString(3), f,
                rs.getTimestamp(14) != null, rs.getTimestamp(15).toInstant(),
                rs.getTimestamp(16) == null ? null : rs.getTimestamp(16).toInstant(), rs.getTimestamp(17).toInstant(),
                rs.getInt(18), rs.getObject(19, UUID.class), rs.getObject(20, UUID.class));
    }

    private Row find(UUID id, boolean lock) {
        return jdbc.sql(SELECT + " WHERE id = ?" + (lock ? " FOR UPDATE" : "")).param(id).query((rs, n) -> row(rs))
                .optional().orElseThrow(ApiException::notFound);
    }

    private Row rowByLink(String token, boolean lock) {
        Row r = jdbc.sql(SELECT + " WHERE link_hash = ?" + (lock ? " FOR UPDATE" : "")).param(hash(token))
                .query((rs, n) -> row(rs)).optional().orElseThrow(OnboardingService::linkEnded);
        if (!time.now().isBefore(r.linkExpires())) throw linkEnded();
        return r;
    }

    private RequestView view(Row r, boolean withWarnings) {
        return new RequestView(r.id(), r.status(), r.note(), r.form(), names(r.form().specialtyIds()), r.passwordSet(),
                time.local(r.created()), time.local(r.decided()), r.version(), r.clinicId(),
                withWarnings && r.clinicId() == null ? warnings(r) : List.of());
    }

    private List<String> warnings(Row r) {
        Form f = r.form();
        List<String> out = new java.util.ArrayList<>(jdbc.sql("""
                SELECT CASE WHEN lower(registration_number) = lower(?) THEN 'Same registration number as ' ELSE 'Same phone as ' END
                  || name FROM clinic WHERE lower(registration_number) = lower(?) OR phone = ? ORDER BY name LIMIT 5""")
                .params(f.registrationNumber(), f.registrationNumber(), f.phone()).query(String.class).list());
        if (accounts.emailInUse(f.adminEmail())) {
            out.add("This email already has an account, so the request cannot be approved with it");
        }
        return out;
    }

    private List<String> names(List<UUID> ids) {
        return jdbc.sql("SELECT name FROM specialty_catalogue WHERE id = ANY (?) ORDER BY name")
                .param(ids.toArray(UUID[]::new)).query(String.class).list();
    }

    private Form clean(Form f) {
        List<UUID> ids = f.specialtyIds().stream().distinct().toList();
        if (names(ids).size() != ids.size()) throw ApiException.invalid("specialtyIds", "unknown specialty");
        if ("MULTI_SPECIALTY".equals(f.kind()) && ids.size() < 2) {
            throw ApiException.invalid("specialtyIds", "choose every specialty you offer, at least two");
        }
        List<DoctorLine> doctors = new java.util.ArrayList<>();
        for (int i = 0; i < f.doctors().size(); i++) {
            DoctorLine d = f.doctors().get(i);
            // with one specialty there is nothing to choose; with none there is nothing to set
            UUID specialty = d.specialtyId() == null && ids.size() == 1 ? ids.getFirst() : d.specialtyId();
            if (specialty == null ? !ids.isEmpty() : !ids.contains(specialty)) {
                throw ApiException.invalid("doctors[" + i + "].specialtyId", "choose one of your specialties");
            }
            String number = d.registrationNumber().trim();
            if (doctors.stream().anyMatch(x -> x.registrationNumber().equalsIgnoreCase(number))) {
                throw ApiException.invalid("doctors[" + i + "].registrationNumber", "this number is already in the list");
            }
            doctors.add(new DoctorLine(withTitle(d.name()), number, specialty));
        }
        return new Form(f.kind(), f.name().trim(), f.registrationNumber().trim(), f.addressLine().trim(), f.city().trim(),
                f.phone().trim(), ids, List.copyOf(doctors), f.adminName().trim(), f.adminEmail().trim().toLowerCase(Locale.ROOT),
                PhoneNumber.parse("adminWhatsapp", f.adminWhatsapp()).value());
    }

    /** Doctors are shown as "Dr Rao" everywhere, however the name was typed. */
    private static String withTitle(String typed) {
        String name = typed.trim().replaceAll("\\s+", " ").replaceFirst("(?i)^(dr\\.?|doctor) ", "");
        return "Dr " + name;
    }

    private void event(UUID actorId, UUID id, UUID clinicId, String event, RequestState from, RequestState to, String reason) {
        audit.write(new DecisionEventWriter.Event(clinicId, actorId, null, "CLINIC_REQUEST", id, event,
                from == null ? null : from.name(), to == null ? null : to.name(), reason, Map.of()));
    }

    private String newToken() {
        byte[] b = new byte[32];
        random.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ApiException linkEnded() {
        return new ApiException(HttpStatus.NOT_FOUND, ErrorCode.LINK_ENDED,
                "This link does not work any more. Ask CareRelay for a new one.");
    }

    private static ApiException alreadyOpen() {
        return new ApiException(HttpStatus.CONFLICT, ErrorCode.EMAIL_TAKEN, "This email already has an open request.");
    }
}
