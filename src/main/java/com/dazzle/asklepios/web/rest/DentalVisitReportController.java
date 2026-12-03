package com.dazzle.asklepios.web.rest;

import com.dazzle.asklepios.service.DentalVisitReportPdfRenderService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/** Printable dental visit report of one dental encounter. */
@RestController
@RequestMapping("/api/analytics/dental-visit-reports")
public class DentalVisitReportController {

    private final DentalVisitReportPdfRenderService pdfRenderService;

    public DentalVisitReportController(DentalVisitReportPdfRenderService pdfRenderService) {
        this.pdfRenderService = pdfRenderService;
    }

    /**
     * @param scanIds attachments printed on the 3D Scan pages (comma-separated ids)
     * @param xrayIds attachments printed on the X-Ray pages (comma-separated ids)
     */
    @GetMapping("/{encounterId}/pdf")
    public ResponseEntity<byte[]> pdf(
            @PathVariable Long encounterId,
            @RequestParam(defaultValue = "en") String lang,
            @RequestParam(required = false) String scanIds,
            @RequestParam(required = false) String xrayIds
    ) {
        byte[] pdf = pdfRenderService.generate(encounterId, lang, parseIds(scanIds), parseIds(xrayIds));
        return ResponseEntity.ok()
                .header("Content-Disposition", "inline; filename=dental-visit-report-" + encounterId + ".pdf")
                .header("Content-Type", "application/pdf")
                .body(pdf);
    }

    private List<Long> parseIds(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        for (String part : raw.split(",")) {
            if (!part.isBlank()) {
                ids.add(Long.valueOf(part.trim()));
            }
        }
        return ids;
    }
}
