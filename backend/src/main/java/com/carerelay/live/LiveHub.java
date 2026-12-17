package com.carerelay.live;

import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.events.LiveHint;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * P1 (F45) live updates with Server-Sent Events. Every committed state change (an audited {@link LiveHint}) is
 * forwarded to the browsers of the same clinic as a bare topic ("APPOINTMENT", "OFFER", ...), never with data or
 * ids, so nothing private travels this way. The browser refetches; if the stream drops, a normal refresh always
 * shows the authoritative state (T09).
 *
 * <p>{@code AFTER_COMMIT} matters: a hint for a change that rolled back is never sent.
 */
@Component
public class LiveHub {
    private static final Logger log = LoggerFactory.getLogger(LiveHub.class);

    private final Map<UUID, Set<SseEmitter>> byClinic = new ConcurrentHashMap<>();
    private final CareRelayProperties props;

    public LiveHub(CareRelayProperties props) {
        this.props = props;
    }

    public SseEmitter subscribe(UUID clinicId) {
        SseEmitter emitter = new SseEmitter(30 * 60 * 1000L);
        Set<SseEmitter> set = byClinic.computeIfAbsent(clinicId, k -> new CopyOnWriteArraySet<>());
        set.add(emitter);
        Runnable remove = () -> set.remove(emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());
        send(emitter, "hello", "connected");
        return emitter;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(LiveHint hint) {
        if (!props.features().sse() || hint.clinicId() == null) return;
        Set<SseEmitter> set = byClinic.get(hint.clinicId());
        if (set == null) return;
        for (SseEmitter e : set) {
            if (!send(e, "change", hint.topic())) set.remove(e);
        }
    }

    @Scheduled(fixedDelay = 25_000)
    public void heartbeat() {
        byClinic.values().forEach(set -> set.removeIf(e -> !send(e, "ping", "")));
    }

    public int connections() {
        return byClinic.values().stream().mapToInt(Set::size).sum();
    }

    private boolean send(SseEmitter e, String name, String data) {
        try {
            e.send(SseEmitter.event().name(name).data(data));
            return true;
        } catch (IOException | IllegalStateException ex) {
            log.debug("SSE client gone: {}", ex.toString());
            return false;
        }
    }
}
