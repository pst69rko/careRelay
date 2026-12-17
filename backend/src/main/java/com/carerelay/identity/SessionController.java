package com.carerelay.identity;

import com.carerelay.common.security.Actor;
import com.carerelay.common.security.CurrentActor;
import com.carerelay.common.time.ClinicTime;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class SessionController {
    private final AccountService accounts;
    private final ClinicLookup clinics;
    private final SecurityContextRepository contextRepository;
    private final ClinicTime time;
    private final JdbcClient jdbc;

    public SessionController(AccountService accounts, ClinicLookup clinics, SecurityContextRepository repo,
                             ClinicTime time, JdbcClient jdbc) {
        this.accounts = accounts;
        this.clinics = clinics;
        this.contextRepository = repo;
        this.time = time;
        this.jdbc = jdbc;
    }

    public record RegisterRequest(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{3,32}",
                    message = "use 3 to 32 letters, digits, - or _") String alias,
            @NotBlank @Size(min = 8, max = 72, message = "must be 8 to 72 characters") String password,
            UUID clinicId) {}

    public record LoginRequest(@NotBlank String login, @NotBlank String password, UUID clinicId) {}

    public record MeResponse(UUID userId, String role, UUID clinicId, String clinicName, String login,
                             Map<String, Object> profile, OffsetDateTime serverNow) {}

    /** F01: patient self-registration. Unknown fields such as "role" are ignored. */
    @PostMapping("/patients")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> register(@Valid @RequestBody RegisterRequest body) {
        UUID clinicId = clinics.resolve(body.clinicId());
        AccountService.Registered r = accounts.registerPatient(clinicId, body.alias(), body.password());
        return Map.of("patientId", r.patientId(), "alias", r.alias(), "role", "PATIENT");
    }

    /** F02: sign in. The session id is rotated so a pre-login session cannot be fixed by an attacker. */
    @PostMapping("/session")
    public MeResponse login(@Valid @RequestBody LoginRequest body, HttpServletRequest request,
                            HttpServletResponse response) {
        UUID clinicId = clinics.resolve(body.clinicId());
        Actor actor = accounts.authenticate(clinicId, body.login(), body.password());
        HttpSession existing = request.getSession(false);
        if (existing != null) {
            request.changeSessionId();
        } else {
            request.getSession(true);
        }
        var auth = UsernamePasswordAuthenticationToken.authenticated(actor, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + actor.role().name())));
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(auth);
        SecurityContextHolder.setContext(ctx);
        contextRepository.saveContext(ctx, request, response);
        return me(actor);
    }

    @DeleteMapping("/session")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
        return ResponseEntity.noContent().build();
    }

    /**
     * Makes sure the XSRF-TOKEN cookie is set. Browser writes copy that cookie's value into the X-XSRF-TOKEN
     * header (the masked request-attribute value would not match the SPA handler).
     */
    @GetMapping("/session/csrf")
    public Map<String, String> csrf(CsrfToken token) {
        token.getToken(); // loads the deferred token so the cookie is written
        return Map.of("cookieName", "XSRF-TOKEN", "headerName", token.getHeaderName());
    }

    @GetMapping("/me")
    public MeResponse me() {
        return me(CurrentActor.require());
    }

    private MeResponse me(Actor a) {
        String clinicName = jdbc.sql("SELECT name FROM clinic WHERE id = ?").param(a.clinicId())
                .query(String.class).single();
        Map<String, Object> profile = Map.of();
        if (a.patientId() != null) {
            profile = jdbc.sql("SELECT id, alias, default_channel FROM patient WHERE id = ?").param(a.patientId())
                    .query((rs, n) -> Map.<String, Object>of("patientId", rs.getObject(1, UUID.class),
                            "alias", rs.getString(2), "defaultChannel", rs.getString(3)))
                    .single();
        } else if (a.doctorId() != null) {
            profile = jdbc.sql("""
                    SELECT d.id, d.display_name, s.name FROM doctor d JOIN specialty s ON s.id = d.specialty_id
                    WHERE d.id = ?""").param(a.doctorId())
                    .query((rs, n) -> Map.<String, Object>of("doctorId", rs.getObject(1, UUID.class),
                            "displayName", rs.getString(2), "specialty", rs.getString(3)))
                    .single();
        }
        return new MeResponse(a.userId(), a.role().name(), a.clinicId(), clinicName, a.login(), profile,
                time.serverNow());
    }
}
