package com.carerelay.documents;

import com.carerelay.common.security.CurrentActor;
import com.carerelay.documents.ReportFileService.ReportFile;
import com.carerelay.documents.ReportFileService.ReportView;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1")
class ReportFileController {
    private final ReportFileService reports;

    ReportFileController(ReportFileService reports) {
        this.reports = reports;
    }

    @GetMapping("/visit-reports")
    @PreAuthorize("hasAnyRole('PATIENT','DOCTOR','ADMIN')")
    List<ReportView> list(@RequestParam(required = false) UUID patientId) {
        return reports.list(CurrentActor.require(), patientId);
    }

    @PostMapping(path = "/admin/visits/{visitId}/reports", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    ReportView add(@PathVariable UUID visitId, @RequestParam String name, @RequestParam MultipartFile file)
            throws IOException {
        return reports.add(CurrentActor.require(), visitId, name, file.getBytes());
    }

    @GetMapping("/visit-reports/{id}/file")
    @PreAuthorize("hasAnyRole('PATIENT','DOCTOR','ADMIN')")
    ResponseEntity<byte[]> file(@PathVariable UUID id) {
        ReportFile f = reports.open(CurrentActor.require(), id);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.kind().contentType))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(f.name() + "." + f.kind().extension, StandardCharsets.UTF_8).build().toString())
                .cacheControl(CacheControl.noStore()).body(f.content());
    }

    @DeleteMapping("/admin/visit-reports/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable UUID id) {
        reports.remove(CurrentActor.require(), id);
    }
}
