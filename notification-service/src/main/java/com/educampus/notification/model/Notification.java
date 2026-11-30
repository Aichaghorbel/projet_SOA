package com.educampus.notification.model;

import java.time.Instant;

/**
 * Stored notification derived from a Kafka event.
 * Held in-memory (ConcurrentLinkedDeque) in {@link com.educampus.notification.service.NotificationService}.
 */
public record Notification(
        String  id,            // UUID
        Long    studentId,
        Long    examSessionId,
        Long    examId,
        String  grade,
        double  totalScore,
        double  maxScore,
        boolean passed,
        String  message,       // human-readable summary
        Instant receivedAt,
        String  type           // GRADED | SESSION_OPENED
) {
    /** Compatibility constructor for code/tests that build a graded notification. */
    public Notification(String id, Long studentId, Long examSessionId, Long examId, String grade,
                        double totalScore, double maxScore, boolean passed, String message,
                        Instant receivedAt) {
        this(id, studentId, examSessionId, examId, grade, totalScore, maxScore, passed,
                message, receivedAt, "GRADED");
    }

    /** Build a Notification from a graded-exam Kafka event. */
    public static Notification from(ExamGradedEvent event) {
        String msg = String.format(
                "Exam graded: Student %d scored %.1f/%.1f (Grade: %s, %s)",
                event.studentId(),
                event.totalScore(),
                event.maxScore(),
                event.grade(),
                event.passed() ? "PASSED ✓" : "FAILED ✗"
        );
        return new Notification(
                java.util.UUID.randomUUID().toString(),
                event.studentId(),
                event.examSessionId(),
                event.examId(),
                event.grade(),
                event.totalScore(),
                event.maxScore(),
                event.passed(),
                msg,
                Instant.now(),
                "GRADED"
        );
    }

    /** Build a Notification from a "session opened" Kafka event. */
    public static Notification from(ExamSessionOpenedEvent event) {
        String msg = String.format(
                "%s : session #%d ouverte par %s — %d min pour passer l'épreuve (fin : %s)",
                event.examTitle() == null ? "Examen" : event.examTitle(),
                event.examSessionId(),
                event.openedBy() == null ? "l'enseignant" : event.openedBy(),
                event.durationMin() == null ? 60 : event.durationMin(),
                event.endsAt() == null ? "—" : event.endsAt()
        );
        return new Notification(
                java.util.UUID.randomUUID().toString(),
                event.studentId(),
                event.examSessionId(),
                event.examId(),
                "OPEN",
                0.0,
                event.durationMin() == null ? 60.0 : event.durationMin().doubleValue(),
                false,
                msg,
                Instant.now(),
                "SESSION_OPENED"
        );
    }
}
