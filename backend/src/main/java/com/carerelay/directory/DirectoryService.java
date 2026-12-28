package com.carerelay.directory;

import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F05, F06: specialties, locations and doctor profiles. Every lookup is scoped to the caller's clinic. */
@Service
public class DirectoryService {
    static final Set<Integer> DURATIONS = Set.of(15, 30, 60);

    private final SpecialtyRepository specialties;
    private final LocationRepository locations;
    private final DoctorRepository doctors;
    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;
    private final DecisionEventWriter audit;
    private final ClinicTime time;

    public DirectoryService(SpecialtyRepository specialties, LocationRepository locations, DoctorRepository doctors,
                            JdbcClient jdbc, PasswordEncoder encoder, DecisionEventWriter audit, ClinicTime time) {
        this.specialties = specialties;
        this.locations = locations;
        this.doctors = doctors;
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.audit = audit;
        this.time = time;
    }

    // ---- views -------------------------------------------------------------------------------------------

    public record SpecialtyView(UUID id, String name, boolean active, int version) {
        static SpecialtyView of(Specialty s) {
            return new SpecialtyView(s.getId(), s.getName(), s.isActive(), s.getVersion());
        }
    }

    public record LocationView(UUID id, String name, String addressLine, int version) {
        static LocationView of(Location l) {
            return new LocationView(l.getId(), l.getName(), l.getAddressLine(), l.getVersion());
        }
    }

    public record DoctorView(UUID id, String displayName, UUID specialtyId, String specialty, UUID locationId,
                             String location, int defaultDurationMinutes, List<Integer> durations, boolean active,
                             int version, String registrationNumber, boolean hasSignIn) {}

    // ---- specialties -------------------------------------------------------------------------------------

    public List<SpecialtyView> listSpecialties(Actor actor) {
        return specialties.findByClinicIdOrderByName(actor.clinicId()).stream()
                .filter(s -> s.isActive() || actor.isAdmin()).map(SpecialtyView::of).toList();
    }

    @Transactional
    public SpecialtyView createSpecialty(Actor actor, String name) {
        try {
            Specialty s = specialties.saveAndFlush(new Specialty(actor.clinicId(), name.trim()));
            linkToCatalogue(s);
            return SpecialtyView.of(s);
        } catch (DataIntegrityViolationException e) {
            throw nameTaken();
        }
    }

    @Transactional
    public SpecialtyView updateSpecialty(Actor actor, UUID id, String name, Boolean active, Integer version) {
        Specialty s = specialties.findByIdAndClinicId(id, actor.clinicId()).orElseThrow(ApiException::notFound);
        checkVersion(version, s.getVersion());
        if (name != null) s.setName(name.trim());
        if (active != null) s.setActive(active);
        try {
            s = specialties.saveAndFlush(s);
            linkToCatalogue(s);
            return SpecialtyView.of(s);
        } catch (DataIntegrityViolationException e) {
            throw nameTaken();
        }
    }

    /** Public search knows other words for a specialty through the shared list; a name not on it still works as typed. */
    private void linkToCatalogue(Specialty s) {
        jdbc.sql("""
                UPDATE specialty SET catalogue_id = (SELECT id FROM specialty_catalogue
                  WHERE lower(name) = lower(:name) OR lower(:name) = ANY (synonyms) ORDER BY name LIMIT 1) WHERE id = :id""")
                .param("name", s.getName()).param("id", s.getId()).update();
    }

    // ---- locations ---------------------------------------------------------------------------------------

    public List<LocationView> listLocations(Actor actor) {
        return locations.findByClinicIdOrderByName(actor.clinicId()).stream().map(LocationView::of).toList();
    }

    @Transactional
    public LocationView createLocation(Actor actor, String name, String addressLine) {
        try {
            return LocationView.of(locations.saveAndFlush(new Location(actor.clinicId(), name.trim(), addressLine)));
        } catch (DataIntegrityViolationException e) {
            throw nameTaken();
        }
    }

    @Transactional
    public LocationView updateLocation(Actor actor, UUID id, String name, String addressLine, Integer version) {
        Location l = locations.findByIdAndClinicId(id, actor.clinicId()).orElseThrow(ApiException::notFound);
        checkVersion(version, l.getVersion());
        if (name != null) l.setName(name.trim());
        if (addressLine != null) l.setAddressLine(addressLine);
        try {
            return LocationView.of(locations.saveAndFlush(l));
        } catch (DataIntegrityViolationException e) {
            throw nameTaken();
        }
    }

    // ---- doctors -----------------------------------------------------------------------------------------

    public List<DoctorView> listDoctors(Actor actor, UUID specialtyId) {
        return doctors.findByClinicIdOrderByDisplayName(actor.clinicId()).stream()
                .filter(d -> d.isActive() || actor.isAdmin())
                .filter(d -> specialtyId == null || specialtyId.equals(d.getSpecialtyId()))
                .map(d -> view(actor.clinicId(), d)).toList();
    }

    public DoctorView getDoctor(Actor actor, UUID id) {
        Doctor d = doctors.findByIdAndClinicId(id, actor.clinicId())
                .filter(x -> x.isActive() || actor.isAdmin() || id.equals(actor.doctorId()))
                .orElseThrow(ApiException::notFound);
        return view(actor.clinicId(), d);
    }

    public record NewDoctor(String login, String password, String displayName, UUID specialtyId,
                            UUID defaultLocationId, Integer defaultDurationMinutes, String registrationNumber) {}

    /** Creates the doctor, with a sign-in when one is given. */
    @Transactional
    public DoctorView createDoctor(Actor actor, NewDoctor in) {
        if (in.specialtyId() != null) {
            specialties.findByIdAndClinicId(in.specialtyId(), actor.clinicId())
                    .orElseThrow(() -> ApiException.invalid("specialtyId", "unknown specialty"));
        }
        locations.findByIdAndClinicId(in.defaultLocationId(), actor.clinicId())
                .orElseThrow(() -> ApiException.invalid("defaultLocationId", "unknown location"));
        int duration = in.defaultDurationMinutes() == null ? 30 : in.defaultDurationMinutes();
        if (!DURATIONS.contains(duration)) {
            throw ApiException.invalid("defaultDurationMinutes", "must be 15, 30 or 60");
        }
        UUID userId = in.login() == null || in.login().isBlank() ? null : createAccount(actor, in.login(), in.password());
        Doctor d = doctors.saveAndFlush(new Doctor(actor.clinicId(), userId, in.specialtyId(),
                in.defaultLocationId(), in.displayName().trim(), duration));
        d.setRegistrationNumber(in.registrationNumber() == null || in.registrationNumber().isBlank() ? null
                : in.registrationNumber().trim());
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), null, "DOCTOR", d.getId(),
                "DOCTOR_CREATED", null, "ACTIVE", null, Map.of()));
        return view(actor.clinicId(), d);
    }

    /** For a doctor who came with the registration and now wants to see their own day. */
    @Transactional
    public DoctorView giveSignIn(Actor actor, UUID id, String login, String password) {
        Doctor d = doctors.findByIdAndClinicId(id, actor.clinicId()).orElseThrow(ApiException::notFound);
        if (d.getUserId() != null) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.ALIAS_TAKEN, "This doctor can already sign in.");
        }
        d.setUserId(createAccount(actor, login, password));
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), null, "DOCTOR", d.getId(),
                "DOCTOR_SIGN_IN_CREATED", null, null, null, Map.of()));
        return view(actor.clinicId(), doctors.saveAndFlush(d));
    }

    private UUID createAccount(Actor actor, String typed, String password) {
        if (password == null) throw ApiException.invalid("password", "choose a password of 8 characters or more");
        String login = typed.trim();
        boolean email = login.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
        // clinics that joined by request sign in with an email, because short names are only unique inside one clinic
        boolean needsEmail = jdbc.sql("SELECT registration_number IS NOT NULL AND NOT is_demo FROM clinic WHERE id = ?")
                .param(actor.clinicId()).query(Boolean.class).single();
        if (!email && (needsEmail || login.contains("@"))) throw ApiException.invalid("login", "enter the doctor's email");
        try {
            return jdbc.sql("""
                    INSERT INTO user_account (clinic_id, login, email, password_hash, role)
                    VALUES (?, ?, ?, ?, 'DOCTOR') RETURNING id""")
                    .params(actor.clinicId(), login, email ? login : null, encoder.encode(password))
                    .query(UUID.class).single();
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.ALIAS_TAKEN, "This sign-in name is already taken.");
        }
    }

    public record DoctorPatch(String displayName, UUID specialtyId, UUID defaultLocationId,
                              Integer defaultDurationMinutes, Boolean active, Integer version,
                              String registrationNumber) {}

    @Transactional
    public DoctorView updateDoctor(Actor actor, UUID id, DoctorPatch p) {
        Doctor d = doctors.findByIdAndClinicId(id, actor.clinicId()).orElseThrow(ApiException::notFound);
        checkVersion(p.version(), d.getVersion());
        if (p.displayName() != null) d.setDisplayName(p.displayName().trim());
        if (p.registrationNumber() != null) d.setRegistrationNumber(p.registrationNumber().trim());
        if (p.specialtyId() != null) {
            specialties.findByIdAndClinicId(p.specialtyId(), actor.clinicId())
                    .orElseThrow(() -> ApiException.invalid("specialtyId", "unknown specialty"));
            d.setSpecialtyId(p.specialtyId());
        }
        if (p.defaultLocationId() != null) {
            locations.findByIdAndClinicId(p.defaultLocationId(), actor.clinicId())
                    .orElseThrow(() -> ApiException.invalid("defaultLocationId", "unknown location"));
            d.setDefaultLocationId(p.defaultLocationId());
        }
        if (p.defaultDurationMinutes() != null) {
            if (!DURATIONS.contains(p.defaultDurationMinutes())) {
                throw ApiException.invalid("defaultDurationMinutes", "must be 15, 30 or 60");
            }
            d.setDefaultDurationMinutes(p.defaultDurationMinutes());
        }
        if (Boolean.FALSE.equals(p.active()) && d.isActive()) {
            long future = jdbc.sql("""
                    SELECT count(*) FROM appointment WHERE doctor_id = ? AND start_at > ?
                      AND status IN ('BOOKED','CHECKED_IN','IN_PROGRESS')""")
                    .params(d.getId(), Timestamp.from(time.now())).query(Long.class).single();
            if (future > 0) {
                throw new ApiException(HttpStatus.CONFLICT, ErrorCode.USE_ABSENCE_ENDPOINT,
                        "This doctor has future visits. Block the time with an absence first.", null, null,
                        Map.of("futureVisits", future));
            }
            d.setActive(false);
            audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), null, "DOCTOR", d.getId(),
                    "DOCTOR_DEACTIVATED", "ACTIVE", "INACTIVE", null, Map.of()));
        } else if (Boolean.TRUE.equals(p.active())) {
            d.setActive(true);
        }
        return view(actor.clinicId(), doctors.saveAndFlush(d));
    }

    // ---- helpers -----------------------------------------------------------------------------------------

    private DoctorView view(UUID clinicId, Doctor d) {
        Map<UUID, String> spec = specialties.findByClinicIdOrderByName(clinicId).stream()
                .collect(Collectors.toMap(Specialty::getId, Specialty::getName));
        Map<UUID, String> loc = locations.findByClinicIdOrderByName(clinicId).stream()
                .collect(Collectors.toMap(Location::getId, Location::getName));
        List<Integer> durations = jdbc.sql("""
                SELECT DISTINCT duration_minutes FROM schedule_rule WHERE doctor_id = ? AND active
                ORDER BY duration_minutes""").param(d.getId()).query(Integer.class).list();
        if (durations.isEmpty()) durations = List.of(d.getDefaultDurationMinutes());
        return new DoctorView(d.getId(), d.getDisplayName(), d.getSpecialtyId(), d.getSpecialtyId() == null ? null : spec.get(d.getSpecialtyId()),
                d.getDefaultLocationId(), loc.get(d.getDefaultLocationId()), d.getDefaultDurationMinutes(),
                durations, d.isActive(), d.getVersion(), d.getRegistrationNumber(), d.getUserId() != null);
    }

    private static void checkVersion(Integer expected, int actual) {
        if (expected != null && expected != actual) {
            throw new ApiException(HttpStatus.PRECONDITION_FAILED, ErrorCode.STALE_VERSION,
                    "Someone else changed this record. Reload and try again.", null, "REFRESH", null);
        }
    }

    private static ApiException nameTaken() {
        return new ApiException(HttpStatus.CONFLICT, ErrorCode.NAME_TAKEN, "This name is already in use.");
    }

}
