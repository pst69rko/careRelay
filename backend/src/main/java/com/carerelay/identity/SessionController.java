package com.carerelay.identity;

import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.error.ApiError;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.messaging.PhoneNumber;
import com.carerelay.common.security.Actor;
import com.carerelay.common.security.ActorAuthentication;
import com.carerelay.common.security.CurrentActor;
import com.carerelay.common.security.SecurityProperties;
import com.carerelay.common.time.ClinicTime;
import com.carerelay.common.web.TraceIdFilter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Registration, sign-in, token refresh and sign-out.
 *
 * <p>The access token goes back in the JSON body; the SPA keeps it in memory only (never localStorage, where any
 * injected script could read it). The refresh token goes in an HttpOnly, SameSite=Strict cookie scoped to
 * {@value SecurityProperties#REFRESH_COOKIE_PATH}, so scripts cannot read it and the browser sends it to
 * nothing but these endpoints.
 */
@RestController
@RequestMapping("/api/v1")
public class SessionController {
    private final SignInService signIn;
    private final AccountService accounts;
    private final ClinicLookup clinics;
    private final ClinicTime time;
    private final JdbcClient jdbc;
    private final SecurityProperties props;
    private final CareRelayProperties app;

    public SessionController(SignInService signIn, AccountService accounts, ClinicLookup clinics, ClinicTime time,
                             JdbcClient jdbc, SecurityProperties props, CareRelayProperties app) {
        this.app = app;
        this.signIn = signIn;
        this.accounts = accounts;
        this.clinics = clinics;
        this.time = time;
        this.jdbc = jdbc;
        this.props = props;
    }

    public record RegisterRequest(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{3,32}",
                    message = "use 3 to 32 letters, digits, - or _") String alias,
            @NotBlank @Size(min = 8, max = 72, message = "must be 8 to 72 characters") String password,
            UUID clinicId, @Size(max = 100) String fullName, String whatsappNumber, Boolean whatsappConsent) {}

    public record LoginRequest(@NotBlank String login, @NotBlank String password, UUID clinicId) {}

    public record MeResponse(UUID userId, String role, UUID clinicId, String clinicName, String clinicCity, String login,
                             Map<String, Object> profile, OffsetDateTime serverNow) {}

    /** OAuth2-style token response (RFC 6749 section 5.1 field names) plus the signed-in user. */
    public record TokenResponse(String accessToken, String tokenType, long expiresIn, OffsetDateTime expiresAt,
                                MeResponse me) {}

    /** F01: patient self-registration. Unknown fields such as "role" are ignored. */
    @PostMapping("/patients")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> register(@Valid @RequestBody RegisterRequest body) {
        if (!app.features().patientApp()) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.PATIENT_APP_OFF,
                    "Patients cannot register at the moment. Please call your clinic.");
        }
        UUID clinicId = clinics.resolve(body.clinicId());
        PhoneNumber number = body.whatsappNumber() == null || body.whatsappNumber().isBlank() ? null
                : PhoneNumber.parse("whatsappNumber", body.whatsappNumber());
        String name = body.fullName() == null || body.fullName().isBlank() ? null : body.fullName().trim();
        AccountService.Registered r = accounts.registerPatient(clinicId, body.alias(), body.password(),
                new AccountService.Contact(name, number, Boolean.TRUE.equals(body.whatsappConsent()), null));
        return Map.of("patientId", r.patientId(), "alias", r.alias(), "role", "PATIENT");
    }

    /** F02: sign in with an email (staff) or a clinic and alias. Starts a new session (one per device). */
    @PostMapping("/session")
    public ResponseEntity<TokenResponse> login(@Valid @RequestBody LoginRequest body) {
        boolean email = body.clinicId() == null && body.login().contains("@");
        UUID clinicId = email ? null : clinics.resolve(body.clinicId());
        return tokens(signIn.signIn(clinicId, body.login().trim(), body.password()));
    }

    /** Swaps the refresh cookie for a new access token and a new refresh cookie (rotation). */
    @PostMapping("/session/refresh")
    public ResponseEntity<?> refresh(
            @CookieValue(name = SecurityProperties.REFRESH_COOKIE, required = false) String refreshToken) {
        try {
            return tokens(signIn.refresh(refreshToken));
        } catch (ApiException e) {
            // a failed refresh leaves a dead cookie behind: clear it so the browser stops sending it
            return ResponseEntity.status(e.status())
                    .header(HttpHeaders.SET_COOKIE, refreshCookie("", Duration.ZERO).toString())
                    .body(new ApiError(e.code().name(), e.getMessage(), TraceIdFilter.currentTraceId(),
                            null, null, null));
        }
    }

    /** Signs out this device: the session is revoked, so its access tokens stop working at once. */
    @DeleteMapping("/session")
    public ResponseEntity<Void> logout(Authentication auth) {
        if (auth instanceof ActorAuthentication a) signIn.signOut(a.sessionId());
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, refreshCookie("", Duration.ZERO).toString())
                .build();
    }

    /**
     * Makes sure the XSRF-TOKEN cookie is set. Sign-in and refresh copy that cookie's value into the
     * X-XSRF-TOKEN header (double-submit cookie), because they are the two calls the browser authenticates
     * with a cookie.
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

    private ResponseEntity<TokenResponse> tokens(SignInService.TokenPair p) {
        long expiresIn = Duration.between(time.now(), p.accessExpiresAt()).toSeconds();
        TokenResponse body = new TokenResponse(p.accessToken(), "Bearer", expiresIn, time.local(p.accessExpiresAt()),
                me(p.actor()));
        Duration cookieAge = Duration.between(time.now(), p.refreshExpiresAt());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookie(p.refreshToken(), cookieAge).toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(body);
    }

    private ResponseCookie refreshCookie(String value, Duration maxAge) {
        return ResponseCookie.from(SecurityProperties.REFRESH_COOKIE, value)
                .httpOnly(true)
                .secure(props.cookieSecure())
                .sameSite("Strict")
                .path(SecurityProperties.REFRESH_COOKIE_PATH)
                .maxAge(maxAge)
                .build();
    }

    private MeResponse me(Actor a) {
        record Clinic(String name, String city) {}
        Clinic clinic = a.clinicId() == null ? new Clinic("CareRelay", null)
                : jdbc.sql("SELECT name, city FROM clinic WHERE id = ?").param(a.clinicId())
                        .query((rs, n) -> new Clinic(rs.getString(1), rs.getString(2))).single();
        Map<String, Object> profile = Map.of();
        if (a.patientId() != null) {
            profile = jdbc.sql("SELECT id, display_name, default_channel FROM patient WHERE id = ?").param(a.patientId())
                    .query((rs, n) -> Map.<String, Object>of("patientId", rs.getObject(1, UUID.class),
                            "alias", rs.getString(2), "defaultChannel", rs.getString(3)))
                    .single();
        } else if (a.doctorId() != null) {
            profile = jdbc.sql("""
                    SELECT d.id, d.display_name, s.name FROM doctor d LEFT JOIN specialty s ON s.id = d.specialty_id
                    WHERE d.id = ?""").param(a.doctorId())
                    .query((rs, n) -> {
                        Map<String, Object> p = new HashMap<>(Map.of("doctorId", rs.getObject(1, UUID.class),
                                "displayName", rs.getString(2)));
                        if (rs.getString(3) != null) p.put("specialty", rs.getString(3)); // a small clinic may have none
                        return p;
                    }).single();
        } else {
            profile = jdbc.sql("SELECT full_name FROM user_account WHERE id = ? AND full_name IS NOT NULL").param(a.userId())
                    .query((rs, n) -> Map.<String, Object>of("displayName", rs.getString(1))).optional().orElse(profile);
        }
        return new MeResponse(a.userId(), a.role().name(), a.clinicId(), clinic.name(), clinic.city(), a.login(), profile,
                time.serverNow());
    }
}
