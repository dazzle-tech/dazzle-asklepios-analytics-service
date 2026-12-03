package com.dazzle.asklepios.service;

import com.dazzle.asklepios.domain.ApLovValue;
import com.dazzle.asklepios.repository.ApLovValueRepository;
import com.dazzle.asklepios.repository.UserRepository;
import com.dazzle.asklepios.security.SecurityUtils;
import com.dazzle.asklepios.web.rest.errors.BadRequestAlertException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;

import java.io.InputStream;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;

/**
 * Loads one encounter attachment as an inline image for a printed report, after checking that it
 * belongs to the report's patient, is an image, and that the user may download it.
 */
@Service
@Transactional(readOnly = true)
public class ReportAttachmentImageService {

    private static final Set<String> MEDICAL_DOWNLOAD_ROLES = Set.of(
            "HIS_ADMINISTRATOR",
            "PHYSICIAN",
            "NURSE"
    );

    /** A loaded image: {@code src} is a data URI ready for an {@code <img>} tag. */
    public record AttachmentImage(
            Long id,
            String filename,
            String details,
            String encounterNumber,
            Instant uploadedAt,
            String src
    ) {}

    private final JdbcTemplate jdbc;
    private final UserRepository userRepository;
    private final ApLovValueRepository lovRepository;
    private final ReportPdfCommonService reportPdfCommonService;

    private final String bucket;
    private final String region;
    private final String endpoint;
    private final String accessKeyId;
    private final String secretAccessKey;

    public ReportAttachmentImageService(
            JdbcTemplate jdbc,
            UserRepository userRepository,
            ApLovValueRepository lovRepository,
            ReportPdfCommonService reportPdfCommonService,
            @Value("${analytics.attachments.bucket:}") String bucket,
            @Value("${analytics.attachments.region:}") String region,
            @Value("${analytics.attachments.endpoint:}") String endpoint,
            @Value("${analytics.attachments.accessKeyId:}") String accessKeyId,
            @Value("${analytics.attachments.secretAccessKey:}") String secretAccessKey
    ) {
        this.jdbc = jdbc;
        this.userRepository = userRepository;
        this.lovRepository = lovRepository;
        this.reportPdfCommonService = reportPdfCommonService;
        this.bucket = bucket;
        this.region = region;
        this.endpoint = endpoint;
        this.accessKeyId = accessKeyId;
        this.secretAccessKey = secretAccessKey;
    }

    /**
     * Loads an attachment of {@code patientId} as an image, or fails with a {@link BadRequestAlertException}
     * whose key ({@code attachment_unavailable}, {@code attachment_forbidden}, {@code attachment_not_image},
     * {@code attachment_unreadable}) is reported under {@code entity}.
     */
    public AttachmentImage load(Long attachmentId, Long patientId, String entity) {
        AttachmentRow file = jdbc.query(
                """
                SELECT a.id, a.filename, a.mime_type, a.details, a.space_key, a.type, a.created_date,
                       a.deleted_at, e.patient_id, e.encounter_number
                FROM encounter_attachments a
                JOIN patient_encounters e ON e.id = a.encounter_id
                WHERE a.id = ?
                """,
                rs -> rs.next()
                        ? new AttachmentRow(
                                rs.getLong("id"),
                                rs.getString("filename"),
                                rs.getString("mime_type"),
                                rs.getString("details"),
                                rs.getString("space_key"),
                                rs.getString("type"),
                                toInstant(rs.getTimestamp("created_date")),
                                rs.getTimestamp("deleted_at") != null,
                                rs.getLong("patient_id"),
                                rs.getString("encounter_number"))
                        : null,
                attachmentId
        );

        if (file == null || file.deleted()) {
            throw new BadRequestAlertException(
                    "Selected attachment " + attachmentId + " is not available.",
                    entity,
                    "attachment_unavailable"
            );
        }

        if (patientId == null || patientId != file.patientId()) {
            throw new BadRequestAlertException(
                    "Selected attachment " + attachmentId + " does not belong to this patient.",
                    entity,
                    "attachment_forbidden"
            );
        }

        assertDownloadAllowed(file.type(), file.filename(), entity);

        String mime = file.mimeType() == null ? "" : file.mimeType().trim();
        if (!mime.startsWith("image/")) {
            throw new BadRequestAlertException(
                    blank(file.filename(), "A selected file") + " cannot be printed as an image.",
                    entity,
                    "attachment_not_image"
            );
        }

        byte[] bytes = readObject(file.spaceKey(), file.filename(), entity);

        return new AttachmentImage(
                file.id(),
                file.filename(),
                file.details(),
                file.encounterNumber(),
                file.createdDate(),
                "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes)
        );
    }

    private void assertDownloadAllowed(String type, String filename, String entity) {
        if (type == null || type.isBlank()) {
            return;
        }

        ApLovValue lov = lovRepository.findById(type).orElse(null);

        if (lov == null || !"ATAC_TYP_MED".equals(lov.getValueCode())) {
            return;
        }

        String login = SecurityUtils.getCurrentUserLogin().orElse("system");
        String role = userRepository.findByLogin(login)
                .map(user -> user.getJobRole())
                .orElse("");

        if (!MEDICAL_DOWNLOAD_ROLES.contains(role)) {
            throw new BadRequestAlertException(
                    blank(filename, "A selected file") + " cannot be included with your current permission.",
                    entity,
                    "attachment_forbidden"
            );
        }
    }

    private byte[] readObject(String key, String filename, String entity) {
        if (key == null || key.isBlank()) {
            throw new BadRequestAlertException(
                    blank(filename, "A selected image") + " could not be loaded.",
                    entity,
                    "attachment_unreadable"
            );
        }

        try {
            if (bucket == null || bucket.isBlank() || accessKeyId == null || accessKeyId.isBlank()) {
                String url = reportPdfCommonService.publicUrl(key);
                try (InputStream input = URI.create(url).toURL().openStream()) {
                    return input.readAllBytes();
                }
            }

            try (S3Client client = S3Client.builder()
                    .endpointOverride(URI.create(endpoint))
                    .region(Region.of(region))
                    .credentialsProvider(StaticCredentialsProvider.create(
                            AwsBasicCredentials.create(accessKeyId, secretAccessKey)))
                    .build()) {
                return client.getObjectAsBytes(
                        GetObjectRequest.builder().bucket(bucket).key(key).build()
                ).asByteArray();
            }
        } catch (Exception ex) {
            throw new BadRequestAlertException(
                    blank(filename, "A selected image") + " could not be loaded and was not included.",
                    entity,
                    "attachment_unreadable"
            );
        }
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static String blank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private record AttachmentRow(
            long id,
            String filename,
            String mimeType,
            String details,
            String spaceKey,
            String type,
            Instant createdDate,
            boolean deleted,
            long patientId,
            String encounterNumber
    ) {}
}
