package com.educampus.notification.model;

import java.time.Instant;

/** Kafka payload published by SmartSpace when a teacher opens an exam session. */
public record ExamSessionOpenedEvent(
        Long examSessionId,
        Long studentId,
        Long examId,
        String examTitle,
        Integer durationMin,
        Instant startedAt,
        Instant endsAt,
        String openedBy,
        String serviceName
) {
}
