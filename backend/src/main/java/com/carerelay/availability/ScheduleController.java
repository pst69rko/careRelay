package com.carerelay.availability;

import com.carerelay.availability.ScheduleDtos.PreviewResult;
import com.carerelay.availability.ScheduleDtos.PublishResult;
import com.carerelay.availability.ScheduleDtos.ScheduleRequest;
import com.carerelay.availability.ScheduleDtos.ScheduleView;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.security.CurrentActor;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/doctors/{doctorId}/schedule")
@PreAuthorize("hasAnyRole('DOCTOR','ADMIN')")
public class ScheduleController {
    private final ScheduleService service;

    public ScheduleController(ScheduleService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<ScheduleView> get(@PathVariable UUID doctorId) {
        ScheduleView view = service.get(CurrentActor.require(), doctorId);
        return ResponseEntity.ok().eTag("\"" + view.scheduleVersion() + "\"").body(view);
    }

    @PostMapping("/preview")
    public PreviewResult preview(@PathVariable UUID doctorId, @Valid @RequestBody ScheduleRequest body) {
        return service.preview(CurrentActor.require(), doctorId, body);
    }

    @PutMapping
    public ResponseEntity<PublishResult> publish(@PathVariable UUID doctorId,
                                                 @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                                 @Valid @RequestBody ScheduleRequest body) {
        PublishResult result = service.publish(CurrentActor.require(), doctorId, parseVersion(ifMatch), body);
        return ResponseEntity.ok().eTag("\"" + result.scheduleVersion() + "\"").body(result);
    }

    static int parseVersion(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw new ApiException(HttpStatus.PRECONDITION_REQUIRED, ErrorCode.STALE_VERSION,
                    "Send the schedule version in the If-Match header.");
        }
        String v = ifMatch.trim().replace("W/", "").replace("\"", "");
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "If-Match must be a version number.");
        }
    }
}
