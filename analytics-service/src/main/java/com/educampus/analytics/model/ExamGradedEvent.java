package com.educampus.analytics.model;

import java.time.Instant;

/**
 * Kafka event consumed from topic {@code exam.graded}.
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
