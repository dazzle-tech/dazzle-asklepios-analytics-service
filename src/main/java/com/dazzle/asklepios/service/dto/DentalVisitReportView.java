package com.dazzle.asklepios.service.dto;

import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * View model for the dental visit report (one dental encounter). Values are already formatted
 * for the Thymeleaf template; blank text means "not recorded".
 */
@Getter
@Setter
public class DentalVisitReportView {

    private String lang = "en";
    private String dir = "ltr";
    private String facilityName = "";
    private String generatedAt = "";

    private String patientName = "";
    private String mrn = "";
    private String dob = "";
    private String age = "";
    private String gender = "";
    private String dentist = "";
    private String department = "";
    private String chiefComplaint = "";
    private String visitDate = "";
    private String encounterNumber = "";

    private List<ImageView> scanImages = new ArrayList<>();
    private List<ImageView> xrayImages = new ArrayList<>();

    private String intraOral = "";
    private String extraOral = "";
    private boolean chartAvailable;
    private String numberingSystem = "";
    private List<ChartToothView> upperTeeth = new ArrayList<>();
    private List<ChartToothView> lowerTeeth = new ArrayList<>();
    private List<String> findings = new ArrayList<>();
    private List<String> diagnoses = new ArrayList<>();

    private List<TreatmentLineView> performed = new ArrayList<>();
    private List<TreatmentLineView> recommendations = new ArrayList<>();

    private List<NoteView> notes = new ArrayList<>();

    /** Optional configured cover background (data URI or URL); blank draws the plain cover. */
    private String coverImage = "";
    /** Configured static clinic pages (team, about, services, contact), printed after the visit pages. */
    private List<String> staticPages = new ArrayList<>();

    @Getter
    @Setter
    public static class ImageView {
        private String src = "";
        private String caption = "";
    }

    /**
     * One chart tooth: its outline artwork and the state of its five surface boxes
     * ({@code condition}, {@code treatment} or blank).
     */
    @Getter
    @Setter
    public static class ChartToothView {
        private String label = "";
        private String image;
        private boolean upper;
        private boolean missing;
        /** Last tooth on the patient's right in its arch: the midline is drawn after it. */
        private boolean midline;
        private String whole = "";
        private String top = "";
        private String bottom = "";
        private String left = "";
        private String right = "";
        private String center = "";
    }

    @Getter
    @Setter
    public static class TreatmentLineView {
        private String tooth = "";
        private String surface = "";
        private String name = "";
        private String detail = "";
    }

    @Getter
    @Setter
    public static class NoteView {
        private String text = "";
        private String author = "";
        private String date = "";
    }
}
