package com.educampus.academic.kafka;

import com.educampus.academic.entity.*;
import com.educampus.academic.repository.EnrollmentRepository;
import com.educampus.academic.repository.ExamRepository;
import com.educampus.academic.repository.ResultRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Listens to {@code exam.graded} events from SmartSpace gRPC service and persists
 * the normalized grade into {@code academic_db.results} with {@link ResultSource#EXAM_AUTO}.
 */
@Component
@ConditionalOnProperty(name = "academic.kafka.consumer.enabled", havingValue = "true", matchIfMissing = true)
public class ExamGradedAcademicConsumer {

    private static final Logger log = LoggerFactory.getLogger(ExamGradedAcademicConsumer.class);

    private final ExamRepository examRepository;
    private final EnrollmentRepository enrollmentRepository;
    private final ResultRepository resultRepository;

    public ExamGradedAcademicConsumer(
            ExamRepository examRepository,
            EnrollmentRepository enrollmentRepository,
            ResultRepository resultRepository) {
        this.examRepository = examRepository;
        this.enrollmentRepository = enrollmentRepository;
        this.resultRepository = resultRepository;
    }

    @KafkaListener(topics = "exam.graded", groupId = "academic-group")
    @Transactional
    public void onExamGraded(ExamGradedEvent event) {
        if (event == null || event.studentId() == null || event.examId() == null) {
            return;
        }
        Optional<Exam> examOpt = examRepository.findById(event.examId());
        if (examOpt.isEmpty()) {
            log.debug("Exam {} not found in academic_db; skipping EXAM_AUTO result sync", event.examId());
            return;
        }
        Exam exam = examOpt.get();
        Optional<Enrollment> enrollmentOpt = enrollmentRepository
                .findFirstByStudentIdAndCourseIdOrderByIdDesc(event.studentId(), exam.getCourseId());
        if (enrollmentOpt.isEmpty()) {
            log.debug("No enrollment for student {} in course {}; skipping EXAM_AUTO sync",
                    event.studentId(), exam.getCourseId());
            return;
        }

        Enrollment enrollment = enrollmentOpt.get();
        double rawScore = event.totalScore() != null ? event.totalScore() : 0.0;
        double rawMax = (event.maxScore() != null && event.maxScore() > 0) ? event.maxScore() : 20.0;
        double targetMax = exam.getMaxGrade() != null ? exam.getMaxGrade().doubleValue() : 20.0;
        BigDecimal normalizedGrade = BigDecimal.valueOf((rawScore / rawMax) * targetMax)
                .setScale(2, RoundingMode.HALF_UP);

        Result result = resultRepository
                .findByEnrollmentIdAndExamIdAndSessionType(enrollment.getId(), exam.getId(), SessionType.NORMAL)
                .orElseGet(Result::new);

        result.setEnrollmentId(enrollment.getId());
        result.setExamId(exam.getId());
        result.setGrade(normalizedGrade);
        result.setSessionType(SessionType.NORMAL);
        result.setStatus(ResultStatus.PUBLISHED);
        result.setSource(ResultSource.EXAM_AUTO);
        result.setPublishedAt(LocalDateTime.now());
        result.setComment("Auto-synced from gRPC exam session #" + event.examSessionId()
                + " (" + event.grade() + ")");

        resultRepository.save(result);
        log.info("Persisted EXAM_AUTO result ({}/{}) for student={} exam={} in academic_db",
                normalizedGrade, targetMax, event.studentId(), event.examId());
    }
}
