package com.educampus.notification.model;

/**
 * Mirror of {@code ExamGradedEvent} from the smart-space-exam-service.
 * Must match the JSON structure published to Kafka topic {@code exam.graded}.
 */
public record ExamGradedEvent(
        Long    examSessionId,
        Long    studentId,
        Long    examId,
        double  totalScore,
        double  maxScore,
        String  grade,
        boolean passed,
        String  gradedAt,
        String  serviceName
) {}
