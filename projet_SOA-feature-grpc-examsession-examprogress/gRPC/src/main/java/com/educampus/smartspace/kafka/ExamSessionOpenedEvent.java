package com.educampus.smartspace.kafka;

import java.time.Instant;

/**
 * Published on {@code exam.session.opened} when a teacher opens a prepared
 * session for a student. The notification service turns it into a real Kafka
 * notification so the student UI can display the exam to take.
 */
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
    public static ExamSessionOpenedEvent of(Long sessionId, Long studentId, Long examId,
                                            String examTitle, Integer durationMin,
                                            Instant startedAt, Instant endsAt, String openedBy) {
        return new ExamSessionOpenedEvent(sessionId, studentId, examId, examTitle,
                durationMin, startedAt, endsAt, openedBy, "smart-space-exam-service");
    }
}
