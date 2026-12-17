package com.carerelay.common.security;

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
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import tools.jackson.databind.json.JsonMapper;

/**
 * Server-side session (Spring Session JDBC), CSRF cookie-to-header for the SPA, JSON 401/403 bodies.
 * Role checks live on controllers (@PreAuthorize); ownership checks live in services and return 404.
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    public SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, SecurityContextRepository repo, JsonMapper json)
            throws Exception {
        http
            .csrf(csrf -> csrf.spa())
            .securityContext(sc -> sc.securityContextRepository(repo))
            .authorizeHttpRequests(a -> a
                .requestMatchers(HttpMethod.POST, "/api/v1/patients", "/api/v1/session").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/session/csrf").permitAll()
                .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                .requestMatchers("/api/**", "/actuator/**").authenticated()
                .anyRequest().permitAll())
            .exceptionHandling(e -> e
                .authenticationEntryPoint((req, res, ex) ->
                    write(res, json, HttpServletResponse.SC_UNAUTHORIZED, ErrorCode.UNAUTHENTICATED, "Please sign in."))
                .accessDeniedHandler((req, res, ex) ->
                    write(res, json, HttpServletResponse.SC_FORBIDDEN, ErrorCode.FORBIDDEN,
                        "You do not have access to this action, or your session form token is missing.")))
            .formLogin(AbstractHttpConfigurer::disable)
            .httpBasic(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable);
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
