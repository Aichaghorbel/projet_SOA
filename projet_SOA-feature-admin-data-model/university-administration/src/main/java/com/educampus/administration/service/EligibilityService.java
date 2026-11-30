package com.educampus.administration.service;

import com.educampus.administration.exception.InvalidRequestException;
import com.educampus.administration.exception.StudentNotEligibleException;
import com.educampus.administration.exception.StudentNotFoundException;
import com.educampus.administration.generated.StudentStatus;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class EligibilityService {

    private static final Logger log = LoggerFactory.getLogger(EligibilityService.class);
    private static final Pattern ACADEMIC_YEAR = Pattern.compile("^\\d{4}-\\d{4}$");

    /** Jeu de test hors-ligne utilisé uniquement lorsque la base PostgreSQL est désactivée en test unitaire. */
    private static final Map<String, StudentStatus> TEST_STUDENTS = Map.of(
            "STU-001", StudentStatus.ACTIVE,
            "STU-002", StudentStatus.ACTIVE,
            "STU-SUSP", StudentStatus.SUSPENDED,
            "STU-WDR", StudentStatus.WITHDRAWN,
            "STU-GRAD", StudentStatus.GRADUATED,
            "ETU2025101", StudentStatus.ACTIVE,
            "ETU2025102", StudentStatus.ACTIVE);

    private final JdbcTemplate jdbcTemplate;
    private final boolean dbEnabled;

    public EligibilityService() {
        this.jdbcTemplate = null;
        this.dbEnabled = false;
    }

    @Autowired
    public EligibilityService(@Autowired(required = false) JdbcTemplate jdbcTemplate,
                              @Value("${admin.db.enabled:false}") boolean dbEnabled) {
        this.jdbcTemplate = jdbcTemplate;
        this.dbEnabled = dbEnabled && jdbcTemplate != null;
    }

    /**
     * Vérifie l'éligibilité depuis PostgreSQL (university_admin.students) et journalise
     * le contrôle dans university_admin.eligibility_checks + audit_log.
     */
    public StudentStatus checkEligibility(String studentId, String academicYear) {
        if (studentId == null || studentId.isBlank()) {
            logAudit(studentId, "CheckEligibility", "INVALID_REQUEST", "studentId obligatoire");
            throw new InvalidRequestException("studentId obligatoire");
        }
        if (academicYear != null && !ACADEMIC_YEAR.matcher(academicYear).matches()) {
            logAudit(studentId, "CheckEligibility", "INVALID_REQUEST",
                    "academicYear invalide (format attendu : 2026-2027)");
            throw new InvalidRequestException("academicYear invalide (format attendu : 2026-2027)");
        }

        StudentStatus status = resolveStatus(studentId);
        if (status == null) {
            logAudit(studentId, "CheckEligibility", "STUDENT_NOT_FOUND", "Etudiant introuvable : " + studentId);
            throw new StudentNotFoundException(studentId);
        }

        boolean eligible = (status == StudentStatus.ACTIVE);
        String reason = switch (status) {
            case ACTIVE -> null;
            case SUSPENDED -> "compte suspendu";
            case WITHDRAWN -> "etudiant retire";
            case GRADUATED -> "etudiant deja diplome";
        };
        recordEligibilityCheck(studentId, academicYear, eligible, status, reason);

        return switch (status) {
            case ACTIVE -> {
                logAudit(studentId, "CheckEligibility", null, null);
                yield status;
            }
            case SUSPENDED, WITHDRAWN, GRADUATED -> {
                logAudit(studentId, "CheckEligibility", "INVALID_REQUEST", reason);
                throw new StudentNotEligibleException(studentId, reason);
            }
        };
    }

    private StudentStatus resolveStatus(String studentId) {
        if (!dbEnabled) {
            return TEST_STUDENTS.get(studentId);
        }
        List<String> rows = jdbcTemplate.query(
                "SELECT status::text FROM university_admin.students WHERE student_id = ?",
                (rs, rowNum) -> rs.getString(1),
                studentId);
        if (rows.isEmpty()) {
            return null;
        }
        return StudentStatus.valueOf(rows.get(0));
    }

    private void recordEligibilityCheck(String studentId, String academicYear, boolean eligible,
                                        StudentStatus status, String reason) {
        if (!dbEnabled) return;
        try {
            jdbcTemplate.update(
                    "INSERT INTO university_admin.eligibility_checks (student_id, academic_year, eligible, student_status, reason) "
                            + "VALUES (?, ?, ?, ?::university_admin.student_status, ?)",
                    studentId, academicYear, eligible, status.value(), reason);
        } catch (Exception e) {
            log.warn("Could not write eligibility_checks audit row: {}", e.getMessage());
        }
    }

    private void logAudit(String studentId, String operation, String faultCode, String faultMessage) {
        if (!dbEnabled) return;
        try {
            String correlationId = UUID.randomUUID().toString();
            jdbcTemplate.update(
                    "INSERT INTO university_admin.audit_log (student_id, operation, correlation_id, fault_code, fault_message) "
                            + "VALUES (?, ?, ?, ?::university_admin.fault_code, ?)",
                    studentId, operation, correlationId, faultCode, faultMessage);
        } catch (Exception e) {
            log.warn("Could not write audit_log row: {}", e.getMessage());
        }
    }
}
