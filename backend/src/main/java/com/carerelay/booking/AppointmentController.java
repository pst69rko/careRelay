package com.carerelay.booking;

import com.carerelay.common.security.CurrentActor;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/appointments")
public class AppointmentController {
    private final AppointmentQueryService service;

    public AppointmentController(AppointmentQueryService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    public List<AppointmentQueryService.VisitView> list(@RequestParam(defaultValue = "upcoming") String scope,
                                                        @RequestParam(required = false) UUID patientId) {
        return service.list(CurrentActor.require(), patientId, !"history".equals(scope));
    }

    @GetMapping("/{id}")
    public AppointmentQueryService.VisitView get(@PathVariable UUID id) {
        return service.get(CurrentActor.require(), id);
    }
}
