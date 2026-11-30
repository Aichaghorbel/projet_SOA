package com.educampus.smartspace.kafka;

import java.time.Instant;

/**
 * Event published to Kafka topic {@code exam.graded} after an exam session is completed.
 * Consumed by notification-service to persist and expose grade notifications.
 */
public record ExamGradedEvent(
        Long   examSessionId,
        Long   studentId,
        Long   examId,
        double totalScore,
        double maxScore,
        String grade,
        boolean passed,
        String gradedAt,          // ISO-8601 Instant string
        String serviceName        // origin service identifier
) {
    /** Convenience factory used by ExamEventPublisher. */
    public static ExamGradedEvent of(Long examSessionId, Long studentId, Long examId,
                                     double totalScore, double maxScore,
                                     String grade, boolean passed) {
        return new ExamGradedEvent(
                examSessionId, studentId, examId,
                totalScore, maxScore, grade, passed,
                Instant.now().toString(),
                "smart-space-exam-service"
        );
    }
}
