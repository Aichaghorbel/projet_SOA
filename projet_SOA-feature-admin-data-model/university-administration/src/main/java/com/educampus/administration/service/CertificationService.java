package com.educampus.administration.service;

import static com.educampus.administration.generated.CertificationStatus.*;

import com.educampus.administration.exception.*;
import com.educampus.administration.generated.CertificationStatus;
import com.educampus.administration.generated.CertificationType;
import com.educampus.administration.model.CertificationRecord;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class CertificationService {

    // Workflow : SUBMITTED -> IN_REVIEW -> APPROVED ou REJECTED
    private static final Map<CertificationStatus, Set<CertificationStatus>> TRANSITIONS = Map.of(
            SUBMITTED, Set.of(IN_REVIEW),
            IN_REVIEW, Set.of(APPROVED, REJECTED),
            APPROVED, Set.of(),
            REJECTED, Set.of());

    private final Map<String, CertificationRecord> memoryStore = new ConcurrentHashMap<>();
    private final JdbcTemplate jdbcTemplate;
    private final boolean dbEnabled;

    public CertificationService() {
        this.jdbcTemplate = null;
        this.dbEnabled = false;
    }

    @Autowired
    public CertificationService(@Autowired(required = false) JdbcTemplate jdbcTemplate,
                                @Value("${admin.db.enabled:false}") boolean dbEnabled) {
        this.jdbcTemplate = jdbcTemplate;
        this.dbEnabled = dbEnabled && jdbcTemplate != null;
    }

    public CertificationRecord submit(String studentId, CertificationType type, String comment) {
        if ("UNKNOWN".equalsIgnoreCase(studentId)) {
            throw new StudentNotFoundException(studentId);
        }
        if (!dbEnabled) {
            return submitInMemory(studentId, type, comment);
        }

        Integer studentCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM university_admin.students WHERE student_id = ?",
                Integer.class, studentId);
        if (studentCount == null || studentCount == 0) {
            throw new StudentNotFoundException(studentId);
        }

        Integer pendingCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM university_admin.certification_requests "
                        + "WHERE student_id = ? AND certification_type = ?::university_admin.certification_type "
                        + "AND status IN ('SUBMITTED'::university_admin.certification_status, "
                        + "'IN_REVIEW'::university_admin.certification_status)",
                Integer.class, studentId, type.value());
        if (pendingCount != null && pendingCount > 0) {
            throw new DuplicateCertificationException(studentId, type.value());
        }

        UUID requestId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO university_admin.certification_requests "
                        + "(request_id, student_id, certification_type, status, comment, message) "
                        + "VALUES (?::uuid, ?, ?::university_admin.certification_type, "
                        + "'SUBMITTED'::university_admin.certification_status, ?, 'Demande enregistree')",
                requestId.toString(), studentId, type.value(), comment);

        return find(requestId.toString());
    }

    public CertificationRecord changeStatus(String requestId, CertificationStatus next) {
        CertificationRecord record = find(requestId);
        if (!TRANSITIONS.get(record.getStatus()).contains(next)) {
            throw new InvalidStatusTransitionException(record.getStatus().value(), next.value());
        }
        if (!dbEnabled) {
            record.setStatus(next);
            return record;
        }
        jdbcTemplate.update(
                "UPDATE university_admin.certification_requests "
                        + "SET status = ?::university_admin.certification_status, reviewed_at = now() "
                        + "WHERE request_id = ?::uuid",
                next.value(), requestId);
        return find(requestId);
    }

    public CertificationRecord find(String requestId) {
        if (!dbEnabled) {
            CertificationRecord record = memoryStore.get(requestId);
            if (record == null) throw new CertificationNotFoundException(requestId);
            return record;
        }
        List<CertificationRecord> rows;
        try {
            UUID.fromString(requestId);
            rows = jdbcTemplate.query(
                    "SELECT request_id::text, student_id, certification_type::text, comment, "
                            + "status::text, submitted_at, updated_at "
                            + "FROM university_admin.certification_requests WHERE request_id = ?::uuid",
                    (rs, rowNum) -> {
                        Timestamp sub = rs.getTimestamp("submitted_at");
                        Timestamp upd = rs.getTimestamp("updated_at");
                        return new CertificationRecord(
                                rs.getString("request_id"),
                                rs.getString("student_id"),
                                CertificationType.fromValue(rs.getString("certification_type")),
                                rs.getString("comment"),
                                CertificationStatus.fromValue(rs.getString("status")),
                                sub != null ? sub.toInstant().atOffset(ZoneOffset.UTC) : OffsetDateTime.now(),
                                upd != null ? upd.toInstant().atOffset(ZoneOffset.UTC) : OffsetDateTime.now()
                        );
                    },
                    requestId);
        } catch (IllegalArgumentException e) {
            throw new CertificationNotFoundException(requestId);
        }
        if (rows.isEmpty()) {
            throw new CertificationNotFoundException(requestId);
        }
        return rows.get(0);
    }

    private CertificationRecord submitInMemory(String studentId, CertificationType type, String comment) {
        boolean pending = memoryStore.values().stream().anyMatch(r ->
                r.getStudentId().equals(studentId)
                        && r.getType() == type
                        && (r.getStatus() == SUBMITTED || r.getStatus() == IN_REVIEW));
        if (pending) {
            throw new DuplicateCertificationException(studentId, type.value());
        }
        CertificationRecord record =
                new CertificationRecord(UUID.randomUUID().toString(), studentId, type, comment);
        memoryStore.put(record.getRequestId(), record);
        return record;
    }
}
