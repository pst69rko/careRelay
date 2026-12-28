package com.carerelay.common.security;

import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.error.ApiError;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.web.TraceIdFilter;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stateless OAuth2 resource server.
 *
 * <ul>
 *   <li>Every API call carries {@code Authorization: Bearer <JWT>}. The BearerTokenAuthenticationFilter verifies
 *       it through the {@link org.springframework.security.oauth2.jwt.JwtDecoder} and turns it into an
 *       {@link ActorAuthentication}. No HTTP session is created or read.</li>
 *   <li>Coarse rules (who may reach a URL at all) live here; role rules live on controllers with
 *       {@code @PreAuthorize}; ownership checks live in services and return 404 (W1-4).</li>
 *   <li>CSRF: a bearer token is never sent by the browser on its own, so bearer calls need no CSRF token. The
 *       refresh token is a cookie, so the endpoints that read it (sign-in and refresh) keep the double-submit
 *       cookie check.</li>
 * </ul>
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, JsonMapper json, CareRelayProperties props) throws Exception {
        PathPatternRequestMatcher.Builder path = PathPatternRequestMatcher.withDefaults();
        RequestMatcher cookieEndpoints = new OrRequestMatcher(
                path.matcher(HttpMethod.POST, "/api/v1/session"),
                path.matcher(HttpMethod.POST, "/api/v1/session/refresh"));

        AuthenticationEntryPoint unauthenticated = (req, res, ex) -> {
            res.setHeader("WWW-Authenticate", "Bearer");
            write(res, json, HttpServletResponse.SC_UNAUTHORIZED, ErrorCode.UNAUTHENTICATED, "Please sign in.");
        };
        AccessDeniedHandler forbidden = (req, res, ex) -> write(res, json, HttpServletResponse.SC_FORBIDDEN,
                ErrorCode.FORBIDDEN, "You do not have access to this action.");

        http
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .csrf(csrf -> csrf.spa().requireCsrfProtectionMatcher(cookieEndpoints))
            .authorizeHttpRequests(a -> a
                // SSE completes on an ASYNC dispatch; the original request was already authorised.
                .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ASYNC, jakarta.servlet.DispatcherType.ERROR)
                    .permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/patients", "/api/v1/session", "/api/v1/session/refresh")
                    .permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/session/csrf", "/.well-known/jwks.json").permitAll()
                // onboarding requests, the clinic directory and the WhatsApp webhook (which checks Meta's signature)
                .requestMatchers("/api/v1/public/**", "/api/v1/whatsapp/webhook").permitAll()
                .requestMatchers("/api/v1/platform/**").hasRole("PLATFORM_ADMIN")
                .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                .requestMatchers("/api/**", "/actuator/**").authenticated()
                .anyRequest().permitAll())
            .oauth2ResourceServer(rs -> rs
                .jwt(jwt -> jwt.jwtAuthenticationConverter(new ActorJwtConverter(props.features().patientApp())))
                .authenticationEntryPoint(unauthenticated)
                .accessDeniedHandler(forbidden))
            .exceptionHandling(e -> e.authenticationEntryPoint(unauthenticated).accessDeniedHandler(forbidden))
            .formLogin(AbstractHttpConfigurer::disable)
            .httpBasic(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable)
            .requestCache(AbstractHttpConfigurer::disable);
        return http.build();
    }

    private static void write(HttpServletResponse res, JsonMapper json, int status, ErrorCode code, String message)
            throws IOException {
        res.setStatus(status);
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(res.getOutputStream(),
                new ApiError(code.name(), message, TraceIdFilter.currentTraceId(), null, null, null));
    }
}
