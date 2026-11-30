package com.educampus.academic.dto;

import com.educampus.academic.entity.Exam;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Réponse des endpoints /api/v1/academic/exams. */
public record AcademicExamResponse(
        Long id,
        Long courseId,
        String title,
        LocalDate examDate,
        Integer durationMin,
        Long roomId,
        BigDecimal maxGrade,
        LocalDateTime createdAt) {

    public static AcademicExamResponse from(Exam exam) {
        return new AcademicExamResponse(
                exam.getId(),
                exam.getCourseId(),
                exam.getTitle(),
                exam.getExamDate() == null ? null : exam.getExamDate().toLocalDate(),
                exam.getDurationMin(),
                exam.getRoomId(),
                exam.getMaxGrade(),
                exam.getCreatedAt());
    }
}
