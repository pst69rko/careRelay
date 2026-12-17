package com.carerelay.delivery;

import com.carerelay.common.CareRelayProperties;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * P1 (F47) sandbox email. Recipients are always fake addresses on the reserved ".test" domain, so a message can
 * never reach a real person. With {@code spring.mail.host} set (e.g. Mailpit on localhost:1025) it sends over
 * SMTP to that test inbox; otherwise it keeps the last 100 messages in memory for the ops screen.
 */
@Component
class SandboxEmailChannel implements DeliveryChannel {
    private static final Logger log = LoggerFactory.getLogger(SandboxEmailChannel.class);

    private final CareRelayProperties props;
    private final ObjectProvider<JavaMailSender> mail;
    private final java.time.Clock clock;
    private final JdbcClient jdbc;
    private final List<Sent> recent = Collections.synchronizedList(new ArrayList<>());

    record Sent(Instant at, String to, String subject, String body) {}

    SandboxEmailChannel(CareRelayProperties props, ObjectProvider<JavaMailSender> mail, JdbcClient jdbc,
                        java.time.Clock clock) {
        this.clock = clock;
        this.props = props;
        this.mail = mail;
        this.jdbc = jdbc;
    }

    @Override
    public String name() {
        return "SANDBOX_EMAIL";
    }

    @Override
    public boolean enabled() {
        return props.features().email();
    }

    @Override
    public void deliver(Message m) {
        String login = jdbc.sql("SELECT login FROM user_account WHERE id = ?").param(m.recipientUserId())
                .query(String.class).single();
        String to = login.toLowerCase().replaceAll("[^a-z0-9_-]", "") + "@sandbox.carerelay.test";
        JavaMailSender sender = mail.getIfAvailable();
        if (sender != null) {
            SimpleMailMessage msg = new SimpleMailMessage();
            msg.setFrom("no-reply@sandbox.carerelay.test");
            msg.setTo(to);
            msg.setSubject(m.title());
            msg.setText(m.body());
            sender.send(msg);
        } else {
            log.info("Sandbox email to {}: {}", to, m.title());
        }
        recent.addFirst(new Sent(clock.instant(), to, m.title(), m.body()));
        while (recent.size() > 100) recent.removeLast();
    }

    List<Sent> recent() {
        return List.copyOf(recent);
    }
}
