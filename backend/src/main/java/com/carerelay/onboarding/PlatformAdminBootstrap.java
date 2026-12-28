package com.carerelay.onboarding;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Creates the first platform administrator from the environment, because nobody can approve one. There is no screen or
 * API that creates this role. An existing account is left alone.
 */
@Component
class PlatformAdminBootstrap implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(PlatformAdminBootstrap.class);

    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;
    private final String email;
    private final String password;

    PlatformAdminBootstrap(JdbcClient jdbc, PasswordEncoder encoder,
                           @Value("${carerelay.platform-admin.email:}") String email,
                           @Value("${carerelay.platform-admin.password:}") String password) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (email.isBlank()) return;
        if (password.length() < 12) throw new IllegalStateException("PLATFORM_ADMIN_PASSWORD needs 12 or more characters.");
        int added = jdbc.sql("INSERT INTO user_account (login, email, password_hash, role) "
                + "VALUES (?, ?, ?, 'PLATFORM_ADMIN') ON CONFLICT DO NOTHING")
                .params(email, email, encoder.encode(password)).update();
        if (added == 1) log.info("Platform administrator created");
    }
}
