package com.carerelay.whatsapp;

import com.carerelay.common.error.ApiException;
import com.carerelay.common.messaging.PhoneNumber;
import com.carerelay.common.messaging.WhatsAppProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.MediaType;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Meta calls this address when a patient replies or a message is delivered. It is open to the internet, so the body is
 * trusted only after its HMAC-SHA256 signature, made with our app secret, has been checked. The signature covers the
 * exact bytes, hence the raw {@code byte[]} body. An error answer makes Meta deliver again, which is safe because
 * {@link InboundProcessor} acts once per message.
 */
@RestController
@RequestMapping("/api/v1/whatsapp/webhook")
class WebhookController {
    private final WhatsAppProperties props;
    private final JsonMapper json;
    private final InboundProcessor inbound;
    private final MessageStatus status;
    private final TransactionTemplate tx;

    WebhookController(WhatsAppProperties props, JsonMapper json, InboundProcessor inbound, MessageStatus status,
                      TransactionTemplate tx) {
        this.props = props;
        this.json = json;
        this.inbound = inbound;
        this.status = status;
        this.tx = tx;
    }

    /** Meta's one-time check that this address is ours. */
    @GetMapping(produces = MediaType.TEXT_PLAIN_VALUE)
    String verify(@RequestParam("hub.mode") String mode, @RequestParam("hub.verify_token") String token,
                  @RequestParam("hub.challenge") String challenge) {
        if (props.verifyToken().isBlank() || !"subscribe".equals(mode) || !same(props.verifyToken(), token)
                || !challenge.matches("[A-Za-z0-9_-]{1,200}")) {
            throw ApiException.forbidden();
        }
        return challenge;
    }

    @PostMapping
    void receive(@RequestHeader(value = "X-Hub-Signature-256", required = false) String signature,
                 @RequestBody byte[] body) {
        if (props.appSecret().isBlank() || signature == null || !same(sign(body, props.appSecret()), signature)) {
            throw ApiException.forbidden();
        }
        for (JsonNode entry : json.readTree(body).path("entry")) {
            for (JsonNode change : entry.path("changes")) {
                JsonNode value = change.path("value");
                value.path("statuses").forEach(this::receipt);
                value.path("messages").forEach(this::message);
            }
        }
    }

    private void receipt(JsonNode s) {
        String error = "WhatsApp could not deliver it (code " + s.path("errors").path(0).path("code").asInt(0) + ")";
        tx.executeWithoutResult(t -> status.receipt(s.path("id").asString(""),
                s.path("status").asString("").toUpperCase(Locale.ROOT), error));
    }

    private void message(JsonNode m) {
        String button = switch (m.path("type").asString("")) {
            case "button" -> m.path("button").path("payload").asString("");
            case "interactive" -> m.path("interactive").path("button_reply").path("id").asString("");
            default -> null;
        };
        inbound.process(new InboundProcessor.Inbound(m.path("id").asString(),
                PhoneNumber.fromProvider(m.path("from").asString()), button, m.path("text").path("body").asString(null)));
    }

    static String sign(byte[] body, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Constant-time comparison: the answer time tells an attacker nothing about how much of a guess was right. */
    private static boolean same(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
