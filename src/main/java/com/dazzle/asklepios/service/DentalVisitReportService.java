package com.dazzle.asklepios.service;

import com.dazzle.asklepios.domain.Patient;
import com.dazzle.asklepios.repository.PatientRepository;
import com.dazzle.asklepios.service.dto.DentalVisitReportView;
import com.dazzle.asklepios.service.dto.DentalVisitReportView.ChartToothView;
import com.dazzle.asklepios.service.dto.DentalVisitReportView.ImageView;
import com.dazzle.asklepios.service.dto.DentalVisitReportView.NoteView;
import com.dazzle.asklepios.service.dto.DentalVisitReportView.TreatmentLineView;
import com.dazzle.asklepios.web.rest.errors.BadRequestAlertException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Collects one dental visit (encounter) for the printable dental visit report: patient details,
 * selected 3D scan / X-ray images, intra/extra-oral findings and the visit's chart, performed and
 * recommended treatments, and the chart's progress notes.
 */
@Service
@Transactional(readOnly = true)
public class DentalVisitReportService {

    private static final String ENTITY = "dentalVisitReport";
    private static final String CONDITION = "condition";
    private static final String TREATMENT = "treatment";

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private static final Map<String, String> SURFACES = Map.ofEntries(
            Map.entry("MESIAL", "Mesial"),
            Map.entry("DISTAL", "Distal"),
            Map.entry("BUCCAL", "Buccal"),
            Map.entry("LINGUAL", "Lingual"),
            Map.entry("OCCLUSAL", "Occlusal"),
            Map.entry("INCISAL", "Incisal"),
            Map.entry("LABIAL", "Labial"),
            Map.entry("PALATAL", "Palatal"),
            Map.entry("FACIAL", "Facial"),
            Map.entry("WHOLE_TOOTH", "Whole Tooth")
    );

    private final JdbcTemplate jdbc;
    private final PatientRepository patientRepository;
    private final ReportCommonService reportCommonService;
    private final ReportPdfCommonService reportPdfCommonService;
    private final ReportAttachmentImageService attachmentImageService;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final String coverImage;
    private final String staticPages;

    public DentalVisitReportService(
            JdbcTemplate jdbc,
            PatientRepository patientRepository,
            ReportCommonService reportCommonService,
            ReportPdfCommonService reportPdfCommonService,
            ReportAttachmentImageService attachmentImageService,
            @Value("${analytics.dental-report.cover-image:}") String coverImage,
            @Value("${analytics.dental-report.static-pages:}") String staticPages
    ) {
        this.jdbc = jdbc;
        this.patientRepository = patientRepository;
        this.reportCommonService = reportCommonService;
        this.reportPdfCommonService = reportPdfCommonService;
        this.attachmentImageService = attachmentImageService;
        this.coverImage = coverImage;
        this.staticPages = staticPages;
    }

    public DentalVisitReportView load(
            Long encounterId,
            boolean arabic,
            List<Long> scanIds,
            List<Long> xrayIds
    ) {
        Map<String, Object> encounter = jdbc.query(
                """
                SELECT e.id, e.patient_id, e.encounter_number, e.encounter_date, e.created_date,
                       e.chief_complaint, e.practitioner_id, f.name AS facility_name, d.name AS department_name
                FROM patient_encounters e
                LEFT JOIN facility f ON f.id = e.facility_id
                LEFT JOIN department d ON d.id = e.department_id
                WHERE e.id = ?
                """,
                rs -> rs.next() ? row(rs) : null,
                encounterId
        );

        if (encounter == null) {
            throw new BadRequestAlertException("Encounter not found", ENTITY, "notfound");
        }

        Long patientId = longValue(encounter.get("patient_id"));
        Patient patient = patientRepository.findById(patientId)
                .orElseThrow(() -> new BadRequestAlertException("Patient not found", ENTITY, "notfound"));

        ZoneId zone = ZoneId.systemDefault();
        DentalVisitReportView view = new DentalVisitReportView();
        view.setLang(arabic ? "ar" : "en");
        view.setDir(arabic ? "rtl" : "ltr");
        view.setFacilityName(text(encounter.get("facility_name")));
        view.setGeneratedAt(reportPdfCommonService.generatedAtDisplay(null));

        view.setPatientName(blank(reportCommonService.getPatientDisplayName(patient), "—"));
        view.setMrn(blank(patient.getMedicalRecordNumber(), "—"));
        view.setDob(formatDate(toInstant(patient.getDateOfBirth()), zone, false));
        view.setAge(blank(reportCommonService.calculateAge(patient.getDateOfBirth()), "—"));
        view.setGender(labelize(patient.getSexAtBirth()));
        view.setDentist(practitionerName(longValue(encounter.get("practitioner_id"))));
        view.setDepartment(text(encounter.get("department_name")));
        view.setChiefComplaint(chiefComplaint(encounterId, text(encounter.get("chief_complaint"))));
        view.setVisitDate(visitDate(encounter.get("encounter_date"), encounter.get("created_date"), zone));
        view.setEncounterNumber(blank(text(encounter.get("encounter_number")), "—"));

        view.setScanImages(images(scanIds, patientId, zone));
        view.setXrayImages(images(xrayIds, patientId, zone));

        Chart chart = loadChart(encounterId);
        if (chart != null) {
            view.setIntraOral(chart.intraOral());
            view.setExtraOral(chart.extraOral());
            view.setNumberingSystem(chart.numberingSystem());
            applyChart(view, chart);
            view.setNotes(notes(chart.id(), zone));
        }
        view.setDiagnoses(diagnoses(encounterId));
        view.setPerformed(performed(encounterId, chart, zone));
        view.setRecommendations(recommendations(patientId, chart));

        view.setCoverImage(resolveImage(coverImage));
        view.setStaticPages(Arrays.stream(staticPages == null ? new String[0] : staticPages.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .map(this::resolveImage)
                .filter(value -> !value.isEmpty())
                .toList());

        return view;
    }

    private String chiefComplaint(Long encounterId, String recorded) {
        if (!recorded.isBlank()) {
            return recorded;
        }
        // Same fallback as the Clinical Documentation tab: the nurse's latest reason of visit.
        String reason = jdbc.query(
                """
                SELECT reason_of_visit FROM patient_observations_complaints
                WHERE encounter_id = ? AND reason_of_visit IS NOT NULL
                ORDER BY id DESC LIMIT 1
                """,
                rs -> rs.next() ? rs.getString(1) : null,
                encounterId
        );
        return blank(text(reason), "");
    }

    private List<ImageView> images(List<Long> ids, Long patientId, ZoneId zone) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<ImageView> images = new ArrayList<>();
        for (Long id : ids.stream().filter(Objects::nonNull).distinct().toList()) {
            ReportAttachmentImageService.AttachmentImage file = attachmentImageService.load(id, patientId, ENTITY);
            ImageView image = new ImageView();
            image.setSrc(file.src());
            String caption = blank(text(file.details()), blank(file.filename(), ""));
            String uploaded = formatDate(file.uploadedAt(), zone, false);
            image.setCaption("—".equals(uploaded) ? caption : (caption.isBlank() ? uploaded : caption + " · " + uploaded));
            images.add(image);
        }
        return images;
    }

    // ---------------------------------------------------------------- chart

    private Chart loadChart(Long encounterId) {
        Map<String, Object> chart = jdbc.query(
                """
                SELECT id, numbering_system, numbering_labels, intra_oral_findings, extra_oral_findings
                FROM dental_chart WHERE encounter_id = ? ORDER BY id DESC LIMIT 1
                """,
                rs -> rs.next() ? row(rs) : null,
                encounterId
        );
        if (chart == null) {
            return null;
        }
        Long chartId = longValue(chart.get("id"));
        List<ToothRef> teeth = new ArrayList<>(jdbc.query(
                """
                SELECT id, tooth_number, missing FROM dental_chart_tooth
                WHERE chart_id = ? AND (inventory_status IS NULL OR inventory_status = 'ACTIVE')
                """,
                (rs, rowNum) -> new ToothRef(rs.getLong("id"), rs.getString("tooth_number"), rs.getBoolean("missing")),
                chartId
        ));
        teeth.sort(Comparator.comparingInt((ToothRef tooth) -> chartPosition(tooth.number()))
                .thenComparing(ToothRef::number));

        List<ActionRef> actions = teeth.isEmpty() ? List.of() : jdbc.query(
                """
                SELECT ta.tooth_id, ta.tooth_number, ta.surface, ta.note, ta.existing, ta.source_planned_treatment_id,
                       ta.carried_from_action_id, da.description, da.type
                FROM tooth_action ta
                JOIN dental_chart_tooth t ON t.id = ta.tooth_id
                LEFT JOIN dental_action da ON da.id = ta.dental_action_id
                WHERE t.chart_id = ? AND ta.is_cancelled = false
                ORDER BY ta.id
                """,
                (rs, rowNum) -> new ActionRef(
                        rs.getLong("tooth_id"),
                        rs.getString("tooth_number"),
                        rs.getString("surface"),
                        rs.getString("note"),
                        rs.getBoolean("existing") || rs.getObject("carried_from_action_id") != null,
                        rs.getObject("source_planned_treatment_id") != null,
                        rs.getString("description"),
                        rs.getString("type")),
                chartId
        );

        String system = blank(text(chart.get("numbering_system")), "UNIVERSAL");
        return new Chart(
                chartId,
                system,
                parseLabels(text(chart.get("numbering_labels"))),
                text(chart.get("intra_oral_findings")),
                text(chart.get("extra_oral_findings")),
                teeth,
                actions
        );
    }

    private void applyChart(DentalVisitReportView view, Chart chart) {
        view.setChartAvailable(!chart.teeth().isEmpty());

        Map<Long, List<ActionRef>> byTooth = new HashMap<>();
        chart.actions().forEach(action -> byTooth.computeIfAbsent(action.toothId(), ignored -> new ArrayList<>()).add(action));

        List<ChartToothView> upper = new ArrayList<>();
        List<ChartToothView> lower = new ArrayList<>();
        Set<String> findings = new LinkedHashSet<>();

        for (ToothRef tooth : chart.teeth()) {
            ChartToothView cell = new ChartToothView();
            boolean isUpper = isUpperTooth(tooth.number());
            cell.setUpper(isUpper);
            cell.setLabel(chart.label(tooth.number()));
            cell.setMissing(tooth.missing());
            cell.setImage(toothImage(tooth.number()));

            for (ActionRef action : byTooth.getOrDefault(tooth.id(), List.of())) {
                String state = "CONDITION".equals(action.type()) ? CONDITION
                        : "TREATMENT".equals(action.type()) ? TREATMENT : null;
                if (state == null) {
                    continue;
                }
                paintSurface(cell, tooth.number(), action.surface(), state);
                if (CONDITION.equals(state)) {
                    findings.add(cell.getLabel() + " · " + blank(action.description(), "Condition")
                            + surfaceSuffix(action.surface())
                            + (text(action.note()).isBlank() ? "" : " — " + text(action.note())));
                }
            }

            (isUpper ? upper : lower).add(cell);
        }

        markMidline(upper, chart.teeth().stream().filter(t -> isUpperTooth(t.number())).toList());
        markMidline(lower, chart.teeth().stream().filter(t -> !isUpperTooth(t.number())).toList());
        view.setUpperTeeth(upper);
        view.setLowerTeeth(lower);
        view.setFindings(new ArrayList<>(findings));
    }

    private static void markMidline(List<ChartToothView> cells, List<ToothRef> teeth) {
        for (int index = teeth.size() - 1; index >= 0; index--) {
            if (isPatientRight(teeth.get(index).number())) {
                if (index < teeth.size() - 1) {
                    cells.get(index).setMidline(true);
                }
                return;
            }
        }
    }

    /** Condition wins over treatment on the same surface, like the on-screen chart. */
    private static void paintSurface(ChartToothView cell, String toothNumber, String surface, String state) {
        String key = blank(surface, "WHOLE_TOOTH");
        if ("WHOLE_TOOTH".equals(key)) {
            cell.setWhole(merge(cell.getWhole(), state));
            cell.setTop(merge(cell.getTop(), state));
            cell.setBottom(merge(cell.getBottom(), state));
            cell.setLeft(merge(cell.getLeft(), state));
            cell.setRight(merge(cell.getRight(), state));
            cell.setCenter(merge(cell.getCenter(), state));
            return;
        }
        boolean upper = isUpperTooth(toothNumber);
        // Teeth on the patient's right are drawn on the chart's left, so their mesial side faces right.
        boolean mesialOnRight = isPatientRight(toothNumber);
        switch (key) {
            case "OCCLUSAL", "INCISAL" -> cell.setCenter(merge(cell.getCenter(), state));
            case "BUCCAL", "LABIAL", "FACIAL" -> {
                if (upper) cell.setTop(merge(cell.getTop(), state));
                else cell.setBottom(merge(cell.getBottom(), state));
            }
            case "LINGUAL", "PALATAL" -> {
                if (upper) cell.setBottom(merge(cell.getBottom(), state));
                else cell.setTop(merge(cell.getTop(), state));
            }
            case "MESIAL" -> {
                if (mesialOnRight) cell.setRight(merge(cell.getRight(), state));
                else cell.setLeft(merge(cell.getLeft(), state));
            }
            case "DISTAL" -> {
                if (mesialOnRight) cell.setLeft(merge(cell.getLeft(), state));
                else cell.setRight(merge(cell.getRight(), state));
            }
            default -> cell.setCenter(merge(cell.getCenter(), state));
        }
    }

    private static String merge(String current, String next) {
        return CONDITION.equals(current) ? current : next;
    }

    // ----------------------------------------------------------- diagnoses

    private List<String> diagnoses(Long encounterId) {
        return jdbc.query(
                """
                SELECT i.icd_code, i.icd_short_description, i.icd_full_description, pd.suspected, pd.major
                FROM patient_diagnoses pd
                LEFT JOIN icd_diagnosis i ON i.id = pd.diagnosis_id
                WHERE pd.encounter_id = ?
                ORDER BY pd.major DESC NULLS LAST, pd.id
                """,
                (rs, rowNum) -> {
                    String code = text(rs.getString("icd_code"));
                    String description = blank(text(rs.getString("icd_short_description")),
                            text(rs.getString("icd_full_description")));
                    String label = code.isBlank() ? description : (description.isBlank() ? code : code + " — " + description);
                    if (rs.getBoolean("suspected")) {
                        label += " (suspected)";
                    }
                    return label;
                },
                encounterId
        ).stream().filter(label -> !label.isBlank()).toList();
    }

    // ---------------------------------------------------------- treatments

    private List<TreatmentLineView> performed(Long encounterId, Chart chart, ZoneId zone) {
        List<TreatmentLineView> lines = new ArrayList<>();
        Map<Long, String> toothById = chart == null ? Map.of() : chart.toothNumbersById();

        // Treatment plan items completed in this visit.
        jdbc.query(
                """
                SELECT t.tooth_id, t.treatment_scope, t.surface, t.note, t.completed_at, ct.tooth_number,
                       c.code AS cdt_code, c.description AS cdt_description, sv.name AS service_name
                FROM dental_planned_treatment t
                LEFT JOIN dental_chart_tooth ct ON ct.id = t.tooth_id
                LEFT JOIN cdt_code c ON c.id = t.cdt_code_id
                LEFT JOIN service sv ON sv.id = t.service_id
                WHERE t.execution_encounter_id = ? AND t.status = 'COMPLETED' AND t.is_cancelled = false
                ORDER BY t.completed_at NULLS LAST, t.id
                """,
                rs -> {
                    TreatmentLineView line = new TreatmentLineView();
                    line.setTooth(areaLabel(rs.getString("treatment_scope"), rs.getString("tooth_number"), chart));
                    line.setSurface(surfaces(rs.getString("surface")));
                    line.setName(treatmentName(rs.getString("cdt_code"), rs.getString("cdt_description"),
                            rs.getString("service_name")));
                    line.setDetail(text(rs.getString("note")));
                    lines.add(line);
                },
                encounterId
        );

        // Dental procedures recorded on this visit (Dental Procedures sheet).
        jdbc.query(
                """
                SELECT dp.tooth_number, dp.surface, dp.notes, dp.treatment_outcome, dp.filling_material,
                       p.name AS procedure_name, c.code AS cdt_code, c.description AS cdt_description,
                       sv.name AS service_name
                FROM dental_procedure dp
                LEFT JOIN procedure p ON p.id = dp.procedure_id
                LEFT JOIN cdt_code c ON c.id = dp.cdt_code_id
                LEFT JOIN service sv ON sv.id = dp.service_id
                WHERE dp.encounter_id = ? AND dp.is_cancelled = false
                ORDER BY dp.id
                """,
                rs -> {
                    TreatmentLineView line = new TreatmentLineView();
                    line.setTooth(toothList(rs.getString("tooth_number"), chart));
                    line.setSurface(surfaces(rs.getString("surface")));
                    String name = text(rs.getString("procedure_name"));
                    line.setName(name.isBlank()
                            ? treatmentName(rs.getString("cdt_code"), rs.getString("cdt_description"), rs.getString("service_name"))
                            : name);
                    List<String> detail = new ArrayList<>();
                    if (!text(rs.getString("filling_material")).isBlank()) {
                        detail.add("Material: " + text(rs.getString("filling_material")));
                    }
                    if (!text(rs.getString("treatment_outcome")).isBlank()) {
                        detail.add("Outcome: " + text(rs.getString("treatment_outcome")));
                    }
                    if (!text(rs.getString("notes")).isBlank()) {
                        detail.add(text(rs.getString("notes")));
                    }
                    line.setDetail(String.join(" · ", detail));
                    lines.add(line);
                },
                encounterId
        );

        // Treatments charted directly on this visit's chart (not carried over, not from a plan item).
        if (chart != null) {
            for (ActionRef action : chart.actions()) {
                if (!"TREATMENT".equals(action.type()) || action.carried() || action.fromPlan()) {
                    continue;
                }
                TreatmentLineView line = new TreatmentLineView();
                String number = toothById.getOrDefault(action.toothId(), action.toothNumber());
                line.setTooth(chart.label(number));
                line.setSurface(surfaces(action.surface()));
                line.setName(blank(action.description(), "Treatment"));
                line.setDetail(text(action.note()));
                lines.add(line);
            }
        }
        return lines;
    }

    /** Open (not completed, not cancelled) treatment plan items of the patient, from plans still open. */
    private List<TreatmentLineView> recommendations(Long patientId, Chart chart) {
        return jdbc.query(
                """
                SELECT t.treatment_scope, t.surface, t.note, ct.tooth_number, s.session_number,
                       c.code AS cdt_code, c.description AS cdt_description, sv.name AS service_name,
                       p.plan_number, p.title AS plan_title
                FROM dental_planned_treatment t
                LEFT JOIN dental_chart_tooth ct ON ct.id = t.tooth_id
                LEFT JOIN dental_treatment_plan p ON p.id = t.treatment_plan_id
                LEFT JOIN dental_treatment_session s ON s.id = t.treatment_session_id
                LEFT JOIN cdt_code c ON c.id = t.cdt_code_id
                LEFT JOIN service sv ON sv.id = t.service_id
                WHERE t.patient_id = ? AND t.is_cancelled = false AND t.status <> 'COMPLETED'
                  AND (p.id IS NULL OR p.status NOT IN ('CANCELLED', 'COMPLETED'))
                ORDER BY p.id NULLS LAST, s.session_number NULLS LAST, t.id
                """,
                (rs, rowNum) -> {
                    TreatmentLineView line = new TreatmentLineView();
                    line.setTooth(areaLabel(rs.getString("treatment_scope"), rs.getString("tooth_number"), chart));
                    line.setSurface(surfaces(rs.getString("surface")));
                    line.setName(treatmentName(rs.getString("cdt_code"), rs.getString("cdt_description"),
                            rs.getString("service_name")));
                    List<String> detail = new ArrayList<>();
                    if (rs.getObject("session_number") != null) {
                        detail.add("Session " + rs.getInt("session_number"));
                    }
                    if (!text(rs.getString("note")).isBlank()) {
                        detail.add(text(rs.getString("note")));
                    }
                    line.setDetail(String.join(" · ", detail));
                    return line;
                },
                patientId
        );
    }

    // --------------------------------------------------------------- notes

    private List<NoteView> notes(Long chartId, ZoneId zone) {
        return jdbc.query(
                """
                SELECT note, created_by, created_date FROM dental_chart_progress_note
                WHERE chart_id = ? AND deleted_at IS NULL
                ORDER BY created_date, id
                """,
                (rs, rowNum) -> {
                    NoteView note = new NoteView();
                    note.setText(text(rs.getString("note")));
                    note.setAuthor(blank(reportCommonService.getDisplayUserName(rs.getString("created_by")), ""));
                    note.setDate(formatDate(instant(rs.getTimestamp("created_date")), zone, true));
                    return note;
                },
                chartId
        );
    }

    // ------------------------------------------------------------- helpers

    private String practitionerName(Long practitionerId) {
        if (practitionerId == null) {
            return "—";
        }
        String name = jdbc.query(
                "SELECT first_name, last_name FROM practitioner WHERE id = ?",
                rs -> rs.next()
                        ? (blank(rs.getString("first_name"), "") + " " + blank(rs.getString("last_name"), "")).trim()
                        : null,
                practitionerId
        );
        return blank(name, "—");
    }

    private String areaLabel(String scope, String toothNumber, Chart chart) {
        String value = blank(scope, "SPECIFIC_TOOTH");
        return switch (value) {
            case "UPPER_ARCH" -> "Upper Arch";
            case "LOWER_ARCH" -> "Lower Arch";
            case "FULL_MOUTH" -> "Full Mouth";
            case "SPECIFIC_TOOTH" -> toothNumber == null ? "—" : labelFor(toothNumber, chart);
            default -> toothNumber == null ? "Specific Teeth" : labelFor(toothNumber, chart);
        };
    }

    /** dental_procedure.tooth_number holds FDI codes (or legacy Tooth1-style ids), comma-separated. */
    private String toothList(String raw, Chart chart) {
        if (raw == null || raw.isBlank()) {
            return "—";
        }
        return String.join(", ", Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .map(value -> value.startsWith("Tooth") ? labelFor(value, chart) : value)
                .toList());
    }

    private static String labelFor(String toothNumber, Chart chart) {
        return chart == null ? labelForSystem(toothNumber, "UNIVERSAL") : chart.label(toothNumber);
    }

    private static String surfaces(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return String.join(", ", Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .map(value -> SURFACES.getOrDefault(value, labelize(value)))
                .toList());
    }

    private static String surfaceSuffix(String surface) {
        String key = blank(surface, "WHOLE_TOOTH");
        return "WHOLE_TOOTH".equals(key) ? "" : " (" + SURFACES.getOrDefault(key, labelize(key)) + ")";
    }

    private static String treatmentName(String cdtCode, String cdtDescription, String serviceName) {
        String description = text(cdtDescription);
        if (!description.isBlank()) {
            return description;
        }
        String service = text(serviceName);
        if (!service.isBlank()) {
            return service;
        }
        return blank(text(cdtCode), "Treatment");
    }

    private String visitDate(Object encounterDate, Object createdDate, ZoneId zone) {
        if (encounterDate instanceof java.sql.Date date) {
            return DATE.format(date.toLocalDate());
        }
        if (encounterDate instanceof LocalDate date) {
            return DATE.format(date);
        }
        Instant value = instant(encounterDate);
        return formatDate(value != null ? value : instant(createdDate), zone, false);
    }

    private String resolveImage(String location) {
        String value = text(location);
        if (value.isEmpty()) {
            return "";
        }
        if (!value.startsWith("classpath:")) {
            return value;
        }
        String path = value.substring("classpath:".length());
        ClassPathResource resource = new ClassPathResource(path);
        if (!resource.exists()) {
            return "";
        }
        try (InputStream input = resource.getInputStream()) {
            String lower = path.toLowerCase(Locale.ROOT);
            String mime = lower.endsWith(".png") ? "image/png"
                    : lower.endsWith(".svg") ? "image/svg+xml" : "image/jpeg";
            return "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(input.readAllBytes());
        } catch (IOException ex) {
            return "";
        }
    }

    private String toothImage(String toothNumber) {
        int index = toothIndex(toothNumber);
        String path;
        if (isPrimary(toothNumber)) {
            path = "static/dental/pediatric/Color" + (char) ('A' + index - 1) + ".outer.svg";
        } else {
            if (index < 1 || index > 32) {
                return null;
            }
            path = "static/dental/color/Color" + String.format(Locale.ROOT, "%02d", index) + ".outer.svg";
        }
        ClassPathResource resource = new ClassPathResource(path);
        if (!resource.exists()) {
            return null;
        }
        try (InputStream input = resource.getInputStream()) {
            return "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(input.readAllBytes());
        } catch (IOException ex) {
            return null;
        }
    }

    private Map<String, String> parseLabels(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, String>>() {});
        } catch (Exception ex) {
            return Map.of();
        }
    }

    /** Display label of an internal tooth id (Tooth1..Tooth32, ToothA..ToothT) in a numbering system. */
    static String labelForSystem(String toothNumber, String system) {
        if (toothNumber == null) {
            return "—";
        }
        int index = toothIndex(toothNumber);
        boolean primary = isPrimary(toothNumber);
        String universal = toothNumber.replace("Tooth", "");
        if ((!primary && (index < 1 || index > 32)) || (primary && (index < 1 || index > 20))) {
            return universal;
        }
        int quadrant;
        int position;
        int perQuadrant = primary ? 5 : 8;
        if (index <= perQuadrant) {
            quadrant = 1;
            position = perQuadrant + 1 - index;
        } else if (index <= 2 * perQuadrant) {
            quadrant = 2;
            position = index - perQuadrant;
        } else if (index <= 3 * perQuadrant) {
            quadrant = 3;
            position = 3 * perQuadrant + 1 - index;
        } else {
            quadrant = 4;
            position = index - 3 * perQuadrant;
        }
        return switch (blank(system, "UNIVERSAL")) {
            case "FDI" -> String.valueOf(primary ? quadrant + 4 : quadrant) + position;
            case "PALMER" -> (primary ? String.valueOf((char) ('A' + position - 1)) : String.valueOf(position))
                    + switch (quadrant) {
                        case 1 -> "┘";
                        case 2 -> "└";
                        case 3 -> "┐";
                        default -> "┌";
                    };
            default -> universal;
        };
    }

    private static boolean isUpperTooth(String toothNumber) {
        int index = toothIndex(toothNumber);
        return index >= 1 && index <= (isPrimary(toothNumber) ? 10 : 16);
    }

    /** Quadrants 1/4 (5/8 primary): the patient's right side. */
    private static boolean isPatientRight(String toothNumber) {
        int index = toothIndex(toothNumber);
        int perQuadrant = isPrimary(toothNumber) ? 5 : 8;
        return index <= perQuadrant || index > 3 * perQuadrant;
    }

    private static int chartPosition(String toothNumber) {
        int index = toothIndex(toothNumber);
        if (isPrimary(toothNumber)) {
            if (index >= 1 && index <= 10) return index + 2;
            if (index >= 11 && index <= 20) return 23 - index;
        } else {
            if (index >= 1 && index <= 16) return index - 1;
            if (index >= 17 && index <= 32) return 32 - index;
        }
        return Integer.MAX_VALUE;
    }

    private static int toothIndex(String toothNumber) {
        String remainder = toothNumber == null ? "" : toothNumber.replace("Tooth", "");
        if (remainder.length() == 1 && remainder.charAt(0) >= 'A' && remainder.charAt(0) <= 'T') {
            return remainder.charAt(0) - 'A' + 1;
        }
        try {
            return Integer.parseInt(remainder);
        } catch (NumberFormatException ex) {
            return Integer.MAX_VALUE;
        }
    }

    private static boolean isPrimary(String toothNumber) {
        String remainder = toothNumber == null ? "" : toothNumber.replace("Tooth", "");
        return remainder.length() == 1 && remainder.charAt(0) >= 'A' && remainder.charAt(0) <= 'T';
    }

    private static String formatDate(Instant instant, ZoneId zone, boolean withTime) {
        return instant == null ? "—" : (withTime ? DATE_TIME : DATE).format(instant.atZone(zone));
    }

    private static Instant toInstant(java.util.Date date) {
        if (date == null) {
            return null;
        }
        if (date instanceof java.sql.Date sqlDate) {
            return sqlDate.toLocalDate().atStartOfDay(ZoneId.systemDefault()).toInstant();
        }
        return date.toInstant();
    }

    private static Instant instant(Object value) {
        if (value instanceof Timestamp timestamp) {
            return timestamp.toInstant();
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        return null;
    }

    private static Long longValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        return Long.parseLong(value.toString());
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static String blank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String labelize(String value) {
        String raw = blank(value, "—");
        if ("—".equals(raw)) {
            return raw;
        }
        String lower = raw.toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }

    private static Map<String, Object> row(java.sql.ResultSet rs) throws java.sql.SQLException {
        Map<String, Object> values = new LinkedHashMap<>();
        int columns = rs.getMetaData().getColumnCount();
        for (int index = 1; index <= columns; index++) {
            values.put(rs.getMetaData().getColumnLabel(index), rs.getObject(index));
        }
        return values;
    }

    private record ToothRef(long id, String number, boolean missing) {}

    private record ActionRef(
            long toothId,
            String toothNumber,
            String surface,
            String note,
            boolean carried,
            boolean fromPlan,
            String description,
            String type
    ) {}

    private record Chart(
            Long id,
            String numberingSystem,
            Map<String, String> labels,
            String intraOral,
            String extraOral,
            List<ToothRef> teeth,
            List<ActionRef> actions
    ) {
        /** The chart's numbering snapshot wins; otherwise the label in its numbering system. */
        String label(String toothNumber) {
            String snapshot = toothNumber == null ? null : labels.get(toothNumber);
            return snapshot != null && !snapshot.isBlank() ? snapshot.trim() : labelForSystem(toothNumber, numberingSystem);
        }

        Map<Long, String> toothNumbersById() {
            Map<Long, String> byId = new HashMap<>();
            teeth.forEach(tooth -> byId.put(tooth.id(), tooth.number()));
            return byId;
        }
    }
}
