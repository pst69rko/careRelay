package com.carerelay.discovery;

import com.carerelay.common.CareRelayProperties;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Open to everyone, signed in or not. PublicRateLimitFilter bounds how often one address may ask. */
@RestController
@RequestMapping("/api/v1/public")
class PublicController {
    private final SearchService search;
    private final CareRelayProperties props;

    PublicController(SearchService search, CareRelayProperties props) {
        this.search = search;
        this.props = props;
    }

    @GetMapping("/search")
    SearchService.Results search(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "") String city) {
        return search.search(q.length() > 80 ? q.substring(0, 80) : q, city);
    }

    @GetMapping("/clinics/{id}")
    SearchService.ClinicPage clinic(@PathVariable UUID id) {
        return search.page(id);
    }

    @GetMapping("/specialties")
    List<SearchService.SpecialtyOption> specialties() {
        return search.specialties();
    }

    @GetMapping("/cities")
    List<String> cities() {
        return search.cities();
    }

    /** What the pages need before anyone signs in. */
    @GetMapping("/config")
    Map<String, Boolean> config() {
        return Map.of("patientApp", props.features().patientApp());
    }
}
