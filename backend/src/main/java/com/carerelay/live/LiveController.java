package com.carerelay.live;

import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.security.CurrentActor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
public class LiveController {
    private final LiveHub hub;
    private final CareRelayProperties props;

    public LiveController(LiveHub hub, CareRelayProperties props) {
        this.hub = hub;
        this.props = props;
    }

    /** text/event-stream of change hints for the caller's clinic. The browser reads it with fetch + bearer token. */
    @GetMapping(path = "/api/v1/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events() {
        if (!props.features().sse()) throw ApiException.notFound();
        if (CurrentActor.require().isPlatformAdmin()) throw ApiException.forbidden();
        return hub.subscribe(CurrentActor.require().clinicId());
    }
}
