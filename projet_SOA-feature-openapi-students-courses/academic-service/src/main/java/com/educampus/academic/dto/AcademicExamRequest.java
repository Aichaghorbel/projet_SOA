package com.educampus.academic.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

/** Corps des requêtes POST / PUT /api/v1/academic/exams. */
public record AcademicExamRequest(
        @NotNull(message = "courseId est obligatoire")
        @Positive(message = "courseId doit être positif")
        Long courseId,

        @NotBlank(message = "le titre est obligatoire")
        @Size(max = 200, message = "200 caractères maximum")
        String title,

        @NotNull(message = "examDate est obligatoire (YYYY-MM-DD)")
        LocalDate examDate,

        @NotNull(message = "durationMin est obligatoire")
        @Positive(message = "durationMin doit être positif")
        Integer durationMin,

        @Positive(message = "roomId doit être positif lorsqu'il est fourni")
        Long roomId,

        @NotNull(message = "maxGrade est obligatoire")
        @DecimalMin(value = "0.01", message = "maxGrade doit être positif")
        BigDecimal maxGrade) {
}
