package com.dazzle.asklepios.service;

import com.dazzle.asklepios.service.dto.DentalVisitReportView;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Renders the dental visit report as an A4 PDF in the same style as the procedure report. */
@Service
@RequiredArgsConstructor
public class DentalVisitReportPdfRenderService {

    private final SpringTemplateEngine templateEngine;
    private final DentalVisitReportService reportService;
    private final ReportPdfCommonService reportPdfCommonService;

    public byte[] generate(Long encounterId, String lang, List<Long> scanIds, List<Long> xrayIds) {
        boolean arabic = "ar".equalsIgnoreCase(lang);
        DentalVisitReportView report = reportService.load(encounterId, arabic, scanIds, xrayIds);

        Context context = new Context();
        context.setVariable("report", report);
        context.setVariable("logo", reportPdfCommonService.getLogoBase64());
        context.setVariable("lang", report.getLang());
        context.setVariable("dir", report.getDir());
        context.setVariable("labels", labels(arabic));
        context.setVariable("reportCss", css(reportPdfCommonService.getPrimaryColor()));

        String html = templateEngine.process("reports/dental-visit-report", context);
        return reportPdfCommonService.renderPdfWithChromium(html, true);
    }

    /** The procedure report's styles (page, masthead, sections, tables) plus the dental chart. */
    String css(String primaryColor) {
        return (reportPdfCommonService.loadCss("templates/reports/styles/procedure-report.css")
                + "\n"
                + reportPdfCommonService.loadCss("templates/reports/styles/dental-visit-report.css"))
                .replace("__PRIMARY_COLOR__", primaryColor);
    }

    static Map<String, String> labels(boolean arabic) {
        Map<String, String> labels = new HashMap<>();
        labels.put("title", arabic ? "تقرير زيارة الأسنان" : "Dental Visit Report");
        labels.put("patientDetails", arabic ? "بيانات المريض والزيارة" : "Patient Details");
        labels.put("name", arabic ? "الاسم" : "Name");
        labels.put("mrn", arabic ? "رقم الملف" : "MRN");
        labels.put("dentist", arabic ? "طبيب الأسنان" : "Dentist");
        labels.put("chiefComplaint", arabic ? "الشكوى الرئيسية" : "Chief Complaint");
        labels.put("visitDate", arabic ? "تاريخ الزيارة" : "Visit Date");
        labels.put("dobAge", arabic ? "تاريخ الميلاد / العمر" : "DOB / Age");
        labels.put("gender", arabic ? "الجنس" : "Gender");
        labels.put("encounter", arabic ? "رقم الزيارة" : "Encounter No.");
        labels.put("scan", arabic ? "المسح ثلاثي الأبعاد" : "3D Scan");
        labels.put("xray", arabic ? "الأشعة السينية" : "X-Ray");
        labels.put("diagnosis", arabic ? "التشخيص" : "Diagnosis");
        labels.put("intraOral", arabic ? "داخل الفم" : "Intra Oral");
        labels.put("extraOral", arabic ? "خارج الفم" : "Extra Oral");
        labels.put("patientRight", arabic ? "يمين المريض" : "Patient's right");
        labels.put("patientLeft", arabic ? "يسار المريض" : "Patient's left");
        labels.put("condition", arabic ? "حالة" : "Condition");
        labels.put("treatment", arabic ? "علاج" : "Treatment");
        labels.put("missing", arabic ? "مفقود" : "Missing");
        labels.put("findings", arabic ? "الحالات المسجلة" : "Charted findings");
        labels.put("diagnoses", arabic ? "التشخيصات" : "Diagnoses");
        labels.put("noChart", arabic ? "لا يوجد مخطط أسنان لهذه الزيارة." : "No dental chart was recorded for this visit.");
        labels.put("performed", arabic ? "العلاجات المنفذة" : "Treatments Performed");
        labels.put("recommendations", arabic ? "التوصيات" : "Recommendations");
        labels.put("nonePerformed", arabic ? "لم تسجل علاجات منفذة في هذه الزيارة." : "No treatments were recorded as performed in this visit.");
        labels.put("noneRecommended", arabic ? "لا توجد علاجات مقترحة مفتوحة." : "No open recommended treatments.");
        labels.put("tooth", arabic ? "السن" : "Tooth");
        labels.put("notes", arabic ? "ملاحظات" : "Notes");
        labels.put("noNotes", arabic ? "لا توجد ملاحظات تقدم لهذه الزيارة." : "No progress notes were recorded for this visit.");
        labels.put("notRecorded", arabic ? "غير مسجل" : "Not recorded");
        labels.put("generated", arabic ? "تاريخ الإصدار" : "Generated");
        labels.put("printedAt", arabic ? "تاريخ الطباعة" : "Printed");
        labels.put("department", arabic ? "القسم" : "Department");
        labels.put("numbering", arabic ? "نظام الترقيم" : "Numbering");
        labels.put("surface", arabic ? "السطح" : "Surface");
        labels.put("details", arabic ? "التفاصيل" : "Details");
        labels.put("signatures", arabic ? "التوقيعات" : "Signatures");
        return labels;
    }
}
