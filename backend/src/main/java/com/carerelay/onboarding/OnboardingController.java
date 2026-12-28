package com.carerelay.onboarding;

import com.carerelay.common.security.CurrentActor;
import com.carerelay.onboarding.OnboardingService.ClinicView;
import com.carerelay.onboarding.OnboardingService.Decision;
import com.carerelay.onboarding.OnboardingService.DoctorLine;
import com.carerelay.onboarding.OnboardingService.Form;
import com.carerelay.onboarding.OnboardingService.RequestView;
import com.carerelay.onboarding.OnboardingService.StatusView;
import com.carerelay.onboarding.OnboardingService.Submitted;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The public form and the platform administrator's side. Access to {@code /platform/**} is set in SecurityConfig. */
@RestController
@RequestMapping("/api/v1")
class OnboardingController {
    private final OnboardingService service;

    OnboardingController(OnboardingService service) {
        this.service = service;
    }

    public record DoctorBody(@NotBlank @Size(max = 100) String name,
                             @NotBlank @Size(max = 60) String registrationNumber, UUID specialtyId) {}

    public record FormBody(
            @NotNull @Pattern(regexp = "CLINIC|HOSPITAL|MULTI_SPECIALTY") String kind,
            @NotBlank @Size(max = 120) String name,
            @NotBlank @Size(max = 60) String registrationNumber,
            @NotBlank @Size(max = 200) String addressLine,
            @NotBlank @Size(max = 60) String city,
            @NotBlank @Pattern(regexp = "[+0-9 ()-]{6,20}", message = "enter a phone number") String phone,
            @NotNull @Size(max = 40) List<@NotNull UUID> specialtyIds,
            @NotEmpty(message = "add at least one doctor") @Size(max = 200) List<@NotNull @Valid DoctorBody> doctors,
            @NotBlank @Size(max = 100) String adminName,
            @NotBlank @Email @Size(max = 200) String adminEmail,
            @NotBlank String adminWhatsapp) {
        Form toForm() {
            return new Form(kind, name, registrationNumber, addressLine, city, phone, specialtyIds,
                    doctors.stream().map(d -> new DoctorLine(d.name(), d.registrationNumber(), d.specialtyId())).toList(),
                    adminName, adminEmail, adminWhatsapp);
        }
    }

    public record PasswordBody(@NotBlank @Size(min = 8, max = 72, message = "must be 8 to 72 characters") String password) {}

    @PostMapping("/public/clinic-requests")
    @ResponseStatus(HttpStatus.CREATED)
    Submitted submit(@Valid @RequestBody FormBody body) {
        return service.submit(body.toForm());
    }

    @GetMapping("/public/clinic-requests/{token}")
    StatusView status(@PathVariable String token) {
        return service.byLink(token);
    }

    @PutMapping("/public/clinic-requests/{token}")
    StatusView resubmit(@PathVariable String token, @Valid @RequestBody FormBody body) {
        return service.resubmit(token, body.toForm());
    }

    @PostMapping("/public/clinic-requests/{token}/password")
    Map<String, String> password(@PathVariable String token, @Valid @RequestBody PasswordBody body) {
        return service.setPassword(token, body.password());
    }

    // ---- platform administrator -------------------------------------------------------------------------------

    @GetMapping("/platform/requests")
    List<RequestView> list(@RequestParam(required = false) RequestState status) {
        return service.list(status);
    }

    @GetMapping("/platform/requests/{id}")
    RequestView get(@PathVariable UUID id) {
        return service.get(id);
    }

    public record DecisionBody(@NotNull Decision decision, @Size(max = 500) String note, @NotNull Integer version) {}

    @PostMapping("/platform/requests/{id}/decision")
    RequestView decide(@PathVariable UUID id, @Valid @RequestBody DecisionBody b) {
        return service.decide(CurrentActor.require(), id, b.decision(), b.note(), b.version());
    }

    @PostMapping("/platform/requests/{id}/link")
    Submitted newLink(@PathVariable UUID id) {
        return service.newLink(CurrentActor.require(), id);
    }

    @GetMapping("/platform/clinics")
    List<ClinicView> clinics() {
        return service.clinics();
    }

    @PostMapping("/platform/clinics/{id}/suspend")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void suspend(@PathVariable UUID id) {
        service.setActive(CurrentActor.require(), id, false);
    }

    @PostMapping("/platform/clinics/{id}/resume")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resume(@PathVariable UUID id) {
        service.setActive(CurrentActor.require(), id, true);
    }
}
