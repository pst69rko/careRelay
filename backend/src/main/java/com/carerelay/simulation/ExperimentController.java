package com.carerelay.simulation;

import com.carerelay.common.security.CurrentActor;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** F46 policy simulation (P1). Admin only; synthetic data, never patient records. */
@RestController
@PreAuthorize("hasRole('ADMIN')")
public class ExperimentController {
    private final ExperimentService experiments;

    public ExperimentController(ExperimentService experiments) {
        this.experiments = experiments;
    }

    @GetMapping("/api/v1/admin/experiments/defaults")
    public PolicySimulator.Params defaults() {
        return PolicySimulator.Params.defaults();
    }

    @PostMapping("/api/v1/admin/experiments")
    @ResponseStatus(HttpStatus.CREATED)
    public ExperimentService.Summary run(@RequestBody(required = false) PolicySimulator.Params params) {
        return experiments.run(CurrentActor.require(), params);
    }

    @GetMapping("/api/v1/admin/experiments")
    public List<ExperimentService.Summary> list() {
        return experiments.list(CurrentActor.require());
    }

    @GetMapping("/api/v1/admin/experiments/{id}")
    public ExperimentService.Summary get(@PathVariable UUID id) {
        return experiments.get(CurrentActor.require(), id);
    }
}
