package com.educampus.academic.kafka;

import java.time.Instant;

/**
 * Event consumed from {@code exam.graded} topic (produced by gRPC SmartSpace service)
 * to automatically persist official grades into {@code academic_db}.
 */
public record ExamGradedEvent(
        Long examSessionId,
        Long studentId,
        Long examId,
        Double totalScore,
        Double maxScore,
        String grade,
        Boolean passed,
        Instant gradedAt
) {}
