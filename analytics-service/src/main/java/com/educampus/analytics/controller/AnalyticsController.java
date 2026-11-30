package com.educampus.analytics.controller;

import com.educampus.analytics.model.AnalyticsSummary;
import com.educampus.analytics.model.AnalyticsSummary.ExamStat;
import com.educampus.analytics.model.ExamGradedEvent;
import com.educampus.analytics.service.AnalyticsService;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * REST + SSE API exposing live exam statistics computed by the Kafka consumer.
 */
@RestController
@RequestMapping("/api/analytics")
@RequiredArgsConstructor
// CORS centralisé sur l'API Gateway (pas de seconde valeur Access-Control-Allow-Origin).
public class AnalyticsController {

    private final AnalyticsService analyticsService;

    @GetMapping("/summary")
    public ResponseEntity<AnalyticsSummary> getSummary() {
        return ResponseEntity.ok(analyticsService.getSummary());
    }

    @GetMapping("/exams/{examId}")
    public ResponseEntity<ExamStat> getExamStats(@PathVariable Long examId) {
        return analyticsService.getExamStat(examId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/recent")
    public ResponseEntity<List<ExamGradedEvent>> getRecent(@RequestParam(defaultValue = "10") int limit) {
        return ResponseEntity.ok(analyticsService.getRecentEvents(limit));
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream() {
        return analyticsService.subscribe();
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        AnalyticsSummary summary = analyticsService.getSummary();
        return ResponseEntity.ok(Map.of(
                "status", "UP",
                "service", "analytics-service",
                "totalSubmissions", summary.totalSubmissions(),
                "kafka", Map.of("topic", "exam.graded", "groupId", "analytics-group")
        ));
    }
}
