package com.carerelay.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.carerelay.common.messaging.PhoneNumber;
import com.carerelay.common.messaging.WhatsAppProperties;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The Cloud API adapter against a local stand-in for Meta. */
class CloudApiGatewayTest {
    HttpServer meta;
    final AtomicInteger calls = new AtomicInteger();
    volatile int status = 200;
    volatile String reply = "{\"messages\":[{\"id\":\"wamid.X\"}]}";
    volatile String received;
    volatile String token;
    CloudApiGateway gateway;

    @BeforeEach
    void start() throws Exception {
        meta = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        meta.createContext("/", x -> {
            calls.incrementAndGet();
            token = x.getRequestHeaders().getFirst("Authorization");
            received = x.getRequestURI() + " " + new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            byte[] b = reply.getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().add("Content-Type", "application/json");
            x.sendResponseHeaders(status, b.length);
            x.getResponseBody().write(b);
            x.close();
        });
        meta.start();
        gateway = new CloudApiGateway(new WhatsAppProperties(WhatsAppProperties.Mode.CLOUD, Duration.ofMinutes(15),
                LocalTime.of(21, 0), LocalTime.of(8, 0), "http://127.0.0.1:" + meta.getAddress().getPort(), "111", "tok",
                "secret", "verify"), JsonMapper.shared());
    }

    @AfterEach
    void stop() {
        meta.stop(0);
    }

    WhatsAppGateway.Result send() {
        return gateway.send(new WhatsAppGateway.Outgoing(new UUID(0, 1), new PhoneNumber("+915550000101"),
                MessageTemplate.TIME_OFFERED, List.of("Clinic", "Dr Rao", "Fri", "10:15"), "text"));
    }

    @Test
    void sendsTheApprovedTemplateWithButtons() {
        assertThat(send()).isEqualTo(new WhatsAppGateway.Result.Accepted("wamid.X", false));
        assertThat(token).isEqualTo("Bearer tok");
        assertThat(received).startsWith("/111/messages ").contains("\"to\":\"915550000101\"", "carerelay_time_offered",
                "\"payload\":\"" + new UUID(0, 1) + ":ACCEPT\"", ":DECLINE");
    }

    @Test
    void aRefusalIsAnAnswerAndAnOutageOpensTheCircuit() {
        status = 400;
        reply = "{\"error\":{\"code\":131026}}";
        for (int i = 0; i < 8; i++) assertThat(send()).isInstanceOf(WhatsAppGateway.Result.Refused.class);
        reply = "{\"error\":{\"code\":130429}}"; // sending too fast
        assertThatThrownBy(this::send).isInstanceOf(WhatsAppGateway.ProviderUnavailableException.class);
        status = 503;
        for (int i = 0; i < 12; i++) {
            assertThatThrownBy(this::send).isInstanceOf(WhatsAppGateway.ProviderUnavailableException.class);
        }
        assertThat(calls.get()).as("the circuit opened, so later sends never reached the provider").isLessThan(18);
    }

    @Test
    void refusesToStartWithoutItsSecrets() {
        assertThatThrownBy(() -> new CloudApiGateway(new WhatsAppProperties(WhatsAppProperties.Mode.CLOUD, Duration.ofMinutes(15),
                LocalTime.of(21, 0), LocalTime.of(8, 0), "http://x", "111", "tok", "", "verify"), JsonMapper.shared()))
                .hasMessageContaining("WHATSAPP_APP_SECRET");
    }
}
