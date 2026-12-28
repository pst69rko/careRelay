package com.carerelay.directory;

import com.carerelay.common.security.CurrentActor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class DirectoryController {
    private final DirectoryService service;

    public DirectoryController(DirectoryService service) {
        this.service = service;
    }

    public record NameRequest(@NotBlank @Size(max = 80) String name) {}
    public record SpecialtyPatch(@Size(min = 1, max = 80) String name, Boolean active, Integer version) {}
    public record LocationRequest(@NotBlank @Size(max = 80) String name, @Size(max = 200) String addressLine) {}
    public record LocationPatch(@Size(min = 1, max = 80) String name, @Size(max = 200) String addressLine,
                                Integer version) {}
    /** Without a login the doctor is added but cannot sign in; {@link #giveSignIn} adds that later. */
    public record DoctorRequest(@Size(min = 3, max = 200) String login, @Size(min = 8, max = 72) String password,
                                @NotBlank @Size(max = 80) String displayName, UUID specialtyId,
                                @NotNull UUID defaultLocationId, Integer defaultDurationMinutes,
                                @Size(max = 60) String registrationNumber) {}

    @GetMapping("/specialties")
    public List<DirectoryService.SpecialtyView> specialties() {
        return service.listSpecialties(CurrentActor.require());
    }

    @PostMapping("/specialties")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    public DirectoryService.SpecialtyView createSpecialty(@Valid @RequestBody NameRequest body) {
        return service.createSpecialty(CurrentActor.require(), body.name());
    }

    @PatchMapping("/specialties/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public DirectoryService.SpecialtyView updateSpecialty(@PathVariable UUID id, @Valid @RequestBody SpecialtyPatch body) {
        return service.updateSpecialty(CurrentActor.require(), id, body.name(), body.active(), body.version());
    }

    @GetMapping("/locations")
    @PreAuthorize("hasRole('ADMIN')")
    public List<DirectoryService.LocationView> locations() {
        return service.listLocations(CurrentActor.require());
    }

    @PostMapping("/locations")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    public DirectoryService.LocationView createLocation(@Valid @RequestBody LocationRequest body) {
        return service.createLocation(CurrentActor.require(), body.name(), body.addressLine());
    }

    @PatchMapping("/locations/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public DirectoryService.LocationView updateLocation(@PathVariable UUID id, @Valid @RequestBody LocationPatch body) {
        return service.updateLocation(CurrentActor.require(), id, body.name(), body.addressLine(), body.version());
    }

    @GetMapping("/doctors")
    public List<DirectoryService.DoctorView> doctors(@RequestParam(required = false) UUID specialtyId) {
        return service.listDoctors(CurrentActor.require(), specialtyId);
    }

    @GetMapping("/doctors/{id}")
    public DirectoryService.DoctorView doctor(@PathVariable UUID id) {
        return service.getDoctor(CurrentActor.require(), id);
    }

    @PostMapping("/doctors")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    public DirectoryService.DoctorView createDoctor(@Valid @RequestBody DoctorRequest body) {
        return service.createDoctor(CurrentActor.require(), new DirectoryService.NewDoctor(body.login(),
                body.password(), body.displayName(), body.specialtyId(), body.defaultLocationId(),
                body.defaultDurationMinutes(), body.registrationNumber()));
    }

    public record SignInBody(@NotBlank @Size(max = 200) String login, @NotBlank @Size(min = 8, max = 72) String password) {}

    @PostMapping("/doctors/{id}/sign-in")
    @PreAuthorize("hasRole('ADMIN')")
    public DirectoryService.DoctorView giveSignIn(@PathVariable UUID id, @Valid @RequestBody SignInBody body) {
        return service.giveSignIn(CurrentActor.require(), id, body.login(), body.password());
    }

    @PatchMapping("/doctors/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public DirectoryService.DoctorView updateDoctor(@PathVariable UUID id,
                                                    @RequestBody DirectoryService.DoctorPatch body) {
        return service.updateDoctor(CurrentActor.require(), id, body);
    }
}
