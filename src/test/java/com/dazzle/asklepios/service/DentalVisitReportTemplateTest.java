package com.dazzle.asklepios.service;

import com.dazzle.asklepios.service.dto.DentalVisitReportView;
import com.dazzle.asklepios.service.dto.DentalVisitReportView.ChartToothView;
import com.dazzle.asklepios.service.dto.DentalVisitReportView.ImageView;
import com.dazzle.asklepios.service.dto.DentalVisitReportView.NoteView;
import com.dazzle.asklepios.service.dto.DentalVisitReportView.TreatmentLineView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Renders the dental visit report template without a database. */
class DentalVisitReportTemplateTest {

    private SpringTemplateEngine templateEngine;

    @BeforeEach
    void setUp() {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCharacterEncoding("UTF-8");
        resolver.setCacheable(false);
        templateEngine = new SpringTemplateEngine();
        templateEngine.setTemplateResolver(resolver);
    }

    @Test
    void filledVisit_rendersAllSections() {
        String html = render(sampleReport(), false);

        assertTrue(html.contains("Patient Details"));
        assertTrue(html.contains("Toothache upper right"));
        assertTrue(html.contains("3D Scan"));
        assertFalse(html.contains(">X-Ray<"), "No X-ray page without X-ray images");
        assertTrue(html.contains("Gingiva inflamed around 16"));
        assertTrue(html.contains("class=\"s condition\""), "Condition surface is painted");
        assertTrue(html.contains("class=\"s treatment\""), "Treatment surface is painted");
        assertTrue(html.contains("tooth midline"), "Midline after the last right-side tooth");
        assertTrue(html.contains("Composite filling"));
        assertTrue(html.contains("Crown"));
        assertTrue(html.contains("Review in two weeks"));
    }

    @Test
    void emptyVisit_showsPlaceholdersAndSkipsImagePages() {
        DentalVisitReportView report = new DentalVisitReportView();
        report.setPatientName("Jane Doe");
        String html = render(report, false);

        assertTrue(html.contains("No dental chart was recorded for this visit."));
        assertTrue(html.contains("No treatments were recorded as performed in this visit."));
        assertTrue(html.contains("No progress notes were recorded for this visit."));
        assertFalse(html.contains("class=\"slide image-slide\""));
        assertFalse(html.contains("class=\"slide static-page\""));
    }

    @Test
    void arabic_rendersRightToLeft() {
        DentalVisitReportView report = sampleReport();
        report.setLang("ar");
        report.setDir("rtl");
        String html = render(report, true);

        assertTrue(html.contains("dir=\"rtl\""));
        assertTrue(html.contains("بيانات المريض"));
    }

    @Test
    void toothLabels_followTheChartNumberingSystem() {
        assertEquals("18", DentalVisitReportService.labelForSystem("Tooth1", "FDI"));
        assertEquals("11", DentalVisitReportService.labelForSystem("Tooth8", "FDI"));
        assertEquals("21", DentalVisitReportService.labelForSystem("Tooth9", "FDI"));
        assertEquals("38", DentalVisitReportService.labelForSystem("Tooth17", "FDI"));
        assertEquals("31", DentalVisitReportService.labelForSystem("Tooth24", "FDI"));
        assertEquals("41", DentalVisitReportService.labelForSystem("Tooth25", "FDI"));
        assertEquals("48", DentalVisitReportService.labelForSystem("Tooth32", "FDI"));
        assertEquals("55", DentalVisitReportService.labelForSystem("ToothA", "FDI"));
        assertEquals("85", DentalVisitReportService.labelForSystem("ToothT", "FDI"));
        assertEquals("14", DentalVisitReportService.labelForSystem("Tooth14", "UNIVERSAL"));
        assertEquals("8┘", DentalVisitReportService.labelForSystem("Tooth1", "PALMER"));
        assertEquals("A└", DentalVisitReportService.labelForSystem("ToothF", "PALMER"));
    }

    String render(DentalVisitReportView report, boolean arabic) {
        Context context = new Context();
        context.setVariable("report", report);
        context.setVariable("logo", "");
        context.setVariable("lang", report.getLang());
        context.setVariable("dir", report.getDir());
        context.setVariable("labels", DentalVisitReportPdfRenderService.labels(arabic));
        context.setVariable("reportCss", "");
        return templateEngine.process("reports/dental-visit-report", context);
    }

    static DentalVisitReportView sampleReport() {
        DentalVisitReportView report = new DentalVisitReportView();
        report.setFacilityName("Demo Dental Clinic");
        report.setPatientName("Jane Doe");
        report.setMrn("P-000123");
        report.setDob("1990-01-01");
        report.setAge("36 Years");
        report.setGender("Female");
        report.setDentist("Dentist Demo");
        report.setChiefComplaint("Toothache upper right");
        report.setVisitDate("2026-12-01");
        report.setEncounterNumber("E-000456");
        report.setGeneratedAt("2026-12-01 10:00");

        ImageView scan = new ImageView();
        scan.setSrc("data:image/svg+xml;base64,PHN2ZyB4bWxucz0naHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmcnIHdpZHRoPSc0MDAnIGhlaWdodD0nMjAwJz48cmVjdCB3aWR0aD0nNDAwJyBoZWlnaHQ9JzIwMCcgZmlsbD0nIzg4OCcvPjwvc3ZnPg==");
        scan.setCaption("Upper arch scan · 2026-12-01");
        report.setScanImages(List.of(scan));

        report.setIntraOral("Gingiva inflamed around 16.\nDeep caries 16 occlusal.");
        report.setExtraOral("No swelling. TMJ normal.");
        report.setChartAvailable(true);
        report.setNumberingSystem("FDI");
        String[] upper = {"18", "17", "16", "15", "14", "13", "12", "11", "21", "22", "23", "24", "25", "26", "27", "28"};
        String[] lower = {"48", "47", "46", "45", "44", "43", "42", "41", "31", "32", "33", "34", "35", "36", "37", "38"};
        report.setUpperTeeth(teeth(upper, true));
        report.setLowerTeeth(teeth(lower, false));
        report.getUpperTeeth().get(2).setCenter("condition");
        report.getUpperTeeth().get(2).setRight("condition");
        report.getLowerTeeth().get(2).setCenter("treatment");
        report.getUpperTeeth().get(15).setMissing(true);
        report.setFindings(List.of("16 · Caries (Occlusal)", "16 · Caries (Mesial)"));
        report.setDiagnoses(List.of("K02.1 — Caries of dentine"));

        report.setPerformed(List.of(line("46", "Occlusal", "Composite filling", "Material: Composite")));
        report.setRecommendations(List.of(line("16", "", "Crown", "Session 2"), line("Full Mouth", "", "Scaling", "")));

        NoteView note = new NoteView();
        note.setText("Review in two weeks.");
        note.setAuthor("Dentist Demo");
        note.setDate("2026-12-01 10:30");
        report.setNotes(List.of(note));
        return report;
    }

    private static List<ChartToothView> teeth(String[] labels, boolean upper) {
        List<ChartToothView> cells = new ArrayList<>();
        for (String label : labels) {
            ChartToothView cell = new ChartToothView();
            cell.setLabel(label);
            cell.setUpper(upper);
            cells.add(cell);
        }
        cells.get(7).setMidline(true);
        return cells;
    }

    private static TreatmentLineView line(String tooth, String surface, String name, String detail) {
        TreatmentLineView line = new TreatmentLineView();
        line.setTooth(tooth);
        line.setSurface(surface);
        line.setName(name);
        line.setDetail(detail);
        return line;
    }
}
