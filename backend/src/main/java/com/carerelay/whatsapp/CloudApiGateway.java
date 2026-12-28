package com.carerelay.whatsapp;

import com.carerelay.common.messaging.WhatsAppProperties;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Meta's WhatsApp Cloud API. Three guards keep a slow or broken provider from hurting the clinic:
 * short timeouts, a circuit breaker (after repeated failures calls fail at once for 30 seconds instead of each
 * worker waiting for the timeout) and the outbox, which retries later. Booking never waits for any of this.
 */
@Component
@ConditionalOnProperty(prefix = "carerelay.whatsapp", name = "mode", havingValue = "CLOUD")
class CloudApiGateway implements WhatsAppGateway {
    /** Meta error codes for "too fast" and "temporarily down": the same message may succeed later. */
    private static final Set<Integer> TRANSIENT = Set.of(1, 2, 4, 80007, 130429, 131016, 131048, 131056, 131057, 133016);

    private final RestClient http;
    private final JsonMapper json;
    private final String phoneNumberId;
    private final CircuitBreaker breaker = CircuitBreaker.of("whatsapp", CircuitBreakerConfig.custom()
            .slidingWindowSize(10).minimumNumberOfCalls(5).failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofSeconds(30)).permittedNumberOfCallsInHalfOpenState(2)
            .build());

    CloudApiGateway(WhatsAppProperties p, JsonMapper json) {
        require(p.phoneNumberId(), "WHATSAPP_PHONE_NUMBER_ID");
        require(p.accessToken(), "WHATSAPP_ACCESS_TOKEN");
        require(p.appSecret(), "WHATSAPP_APP_SECRET");
        require(p.verifyToken(), "WHATSAPP_VERIFY_TOKEN");
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        factory.setReadTimeout(Duration.ofSeconds(8));
        this.http = RestClient.builder().requestFactory(factory).baseUrl(p.apiBase())
                .defaultHeaders(h -> h.setBearerAuth(p.accessToken())).build();
        this.json = json;
        this.phoneNumberId = p.phoneNumberId();
    }

    private static void require(String value, String variable) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("carerelay.whatsapp.mode is CLOUD, so " + variable + " must be set.");
        }
    }

    @Override
    public Result send(Outgoing m) {
        try {
            // a refusal is an answer, not an outage: it is returned from inside and never opens the circuit
            return breaker.executeSupplier(() -> call(m));
        } catch (CallNotPermittedException e) {
            throw new ProviderUnavailableException("WhatsApp is failing; not calling it for a moment", e);
        }
    }

    private Result call(Outgoing m) {
        try {
            String reply = http.post().uri("/{id}/messages", phoneNumberId).contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(payload(m))).retrieve().body(String.class);
            return new Result.Accepted(json.readTree(reply).path("messages").path(0).path("id").asString(), false);
        } catch (RestClientResponseException e) {
            JsonNode error = errorOf(e.getResponseBodyAsString());
            int code = error.path("code").asInt(0);
            int status = e.getStatusCode().value();
            if (status >= 500 || status == 429 || status == 401 || TRANSIENT.contains(code)) {
                throw new ProviderUnavailableException("WhatsApp answered " + status + " (code " + code + ")", e);
            }
            return new Result.Refused("WhatsApp refused the message (code " + code + ")");
        } catch (RestClientException e) {
            throw new ProviderUnavailableException("WhatsApp could not be reached", e);
        }
    }

    private JsonNode errorOf(String body) {
        try {
            return json.readTree(body).path("error");
        } catch (RuntimeException e) {
            return json.createObjectNode();
        }
    }

    static Map<String, Object> payload(Outgoing m) {
        if (m.template() == null) {
            return Map.of("messaging_product", "whatsapp", "to", m.to().digits(), "type", "text",
                    "text", Map.of("body", m.body()));
        }
        List<Object> components = new ArrayList<>();
        components.add(Map.of("type", "body", "parameters",
                m.params().stream().map(v -> Map.of("type", "text", "text", v)).toList()));
        List<MessageTemplate.Button> buttons = m.template().buttons;
        for (int i = 0; i < buttons.size(); i++) {
            components.add(Map.of("type", "button", "sub_type", "quick_reply", "index", String.valueOf(i),
                    "parameters", List.of(Map.of("type", "payload", "payload", m.id() + ":" + buttons.get(i)))));
        }
        return Map.of("messaging_product", "whatsapp", "to", m.to().digits(), "type", "template",
                "template", Map.of("name", m.template().providerName(), "language", Map.of("code", "en"),
                        "components", components));
    }
}
