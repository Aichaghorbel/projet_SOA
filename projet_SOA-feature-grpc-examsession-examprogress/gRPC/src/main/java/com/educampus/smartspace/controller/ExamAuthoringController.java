package com.educampus.smartspace.controller;

import com.educampus.smartspace.service.ExamAuthoringService;
import com.educampus.smartspace.service.ExamAuthoringService.QuestionRequest;
import com.educampus.smartspace.service.ExamAuthoringService.QuestionResponse;
import com.educampus.smartspace.service.ExamAuthoringService.SessionRequest;
import com.educampus.smartspace.service.ExamAuthoringService.SessionResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * REST facade for exam authoring used by the browser. All operations delegate
 * to {@link ExamAuthoringService}, the same service used by the gRPC adapter.
 * CORS is centralized at the API Gateway — no @CrossOrigin here.
 */
@RestController
@RequestMapping("/api/v1/exams")
@RequiredArgsConstructor
@Slf4j
public class ExamAuthoringController {

    private final ExamAuthoringService authoringService;

    @PostMapping("/questions")
    public ResponseEntity<QuestionResponse> createQuestion(@Valid @RequestBody QuestionRequest request) {
        log.info("REST Authoring: create question for exam={} number={}", request.examId(), request.questionNumber());
        return ResponseEntity.status(201).body(authoringService.createQuestion(request));
    }

    @PutMapping("/questions/{questionId}")
    public QuestionResponse updateQuestion(@PathVariable Long questionId,
                                           @Valid @RequestBody QuestionRequest request) {
        log.info("REST Authoring: update question {}", questionId);
        return authoringService.updateQuestion(questionId, request);
    }

    @DeleteMapping("/questions/{questionId}")
    public ResponseEntity<Void> deleteQuestion(@PathVariable Long questionId) {
        log.info("REST Authoring: delete question {}", questionId);
        authoringService.deleteQuestion(questionId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/sessions")
    public ResponseEntity<SessionResponse> createSession(@Valid @RequestBody SessionRequest request) {
        log.info("REST Authoring: create session exam={} student={}", request.examId(), request.studentId());
        return ResponseEntity.status(201).body(authoringService.createSession(request));
    }

    /** Teacher opens a prepared session: server-side deadline starts now. */
    @PostMapping("/sessions/{sessionId}/open")
    public SessionResponse openSession(@PathVariable Long sessionId,
                                       @RequestParam(required = false) Integer durationMin,
                                       @RequestBody(required = false) Map<String, Object> body) {
        Integer duration = durationMin;
        if (duration == null && body != null && body.get("durationMin") != null) {
            duration = Integer.valueOf(body.get("durationMin").toString());
        }
        log.info("REST Authoring: OPEN session={} duration={}", sessionId, duration);
        return authoringService.openSession(sessionId, duration, "teacher");
    }

    @GetMapping("/sessions")
    public List<SessionResponse> listSessions(
            @RequestParam(required = false) Long studentId,
            @RequestParam(required = false) Long examId) {
        log.info("REST Authoring: list sessions studentId={} examId={}", studentId, examId);
        return authoringService.listSessions(studentId, examId);
    }
}
