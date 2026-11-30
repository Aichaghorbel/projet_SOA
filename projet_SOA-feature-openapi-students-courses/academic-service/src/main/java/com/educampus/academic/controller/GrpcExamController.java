package com.educampus.academic.controller;

import com.educampus.academic.grpc.SmartSpaceGrpcClient;
import com.educampus.academic.grpc.SmartSpaceGrpcClient.StudentAnswer;
import com.educampus.smartspace.grpc.exam.ExamSubmissionResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Pont REST -> gRPC : Academic reçoit une soumission d'examen et la transmet au
 * service Smart Space via {@code ExamService.SubmitExam} avec un deadline de 5 s.
 * C'est le second appel inter-services réel (le premier étant REST -> SOAP).
 */
@RestController
@RequestMapping("/api/v1/academic/exams")
@Tag(name = "Academic -> Smart Space (gRPC)")
public class GrpcExamController {

    private final SmartSpaceGrpcClient grpcClient;

    public GrpcExamController(SmartSpaceGrpcClient grpcClient) {
        this.grpcClient = grpcClient;
    }

    @PostMapping("/sessions/{sessionId}/submit-via-grpc")
    @Operation(summary = "Soumet un examen à Smart Space via gRPC (deadline 5s)")
    public ResponseEntity<GrpcExamResult> submitViaGrpc(
            @PathVariable long sessionId,
            @Valid @RequestBody GrpcExamSubmissionRequest request) {
        List<StudentAnswer> answers = request.answers() == null ? List.of()
                : request.answers().stream()
                        .map(a -> new StudentAnswer(a.questionId(), a.selectedOptionId(), a.textResponse()))
                        .toList();
        ExamSubmissionResponse result = grpcClient.submitExam(
                sessionId, request.examId(), request.studentId(), answers);
        return ResponseEntity.ok(new GrpcExamResult(
                result.getExamSessionId(), result.getTotalScore(), result.getMaxScore(),
                result.getGrade(), result.getPassed()));
    }

    public record GrpcExamSubmissionRequest(
            @NotNull Long examId,
            @NotNull Long studentId,
            List<GrpcAnswer> answers) {
    }

    public record GrpcAnswer(
            @NotNull Long questionId,
            Long selectedOptionId,
            String textResponse) {
    }

    public record GrpcExamResult(
            long examSessionId, double totalScore, double maxScore, String grade, boolean passed) {
    }
}
