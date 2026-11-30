package com.educampus.administration.model;

import com.educampus.administration.generated.CertificationStatus;
import com.educampus.administration.generated.CertificationType;
import java.time.OffsetDateTime;

public class CertificationRecord {
    private final String requestId;
    private final String studentId;
    private final CertificationType type;
    private final String comment;
    private final OffsetDateTime submittedAt;
    private CertificationStatus status;
    private OffsetDateTime updatedAt;

    public CertificationRecord(String requestId, String studentId, CertificationType type, String comment) {
        this(requestId, studentId, type, comment, CertificationStatus.SUBMITTED,
                OffsetDateTime.now(), OffsetDateTime.now());
    }

    public CertificationRecord(String requestId, String studentId, CertificationType type, String comment,
                               CertificationStatus status, OffsetDateTime submittedAt, OffsetDateTime updatedAt) {
        this.requestId = requestId;
        this.studentId = studentId;
        this.type = type;
        this.comment = comment;
        this.status = status;
        this.submittedAt = submittedAt;
        this.updatedAt = updatedAt;
    }

    public String getRequestId() { return requestId; }
    public String getStudentId() { return studentId; }
    public CertificationType getType() { return type; }
    public String getComment() { return comment; }
    public OffsetDateTime getSubmittedAt() { return submittedAt; }
    public CertificationStatus getStatus() { return status; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }

    public void setStatus(CertificationStatus status) {
        this.status = status;
        this.updatedAt = OffsetDateTime.now();
    }
}