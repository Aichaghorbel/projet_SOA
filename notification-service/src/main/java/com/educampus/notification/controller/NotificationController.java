package com.educampus.notification.controller;

import com.educampus.notification.model.Notification;
import com.educampus.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

/**
 * REST API for exam grade notifications.
 *
 * <p>Endpoints consumed by the Angular frontend to show exam results in real-time
 * (polling every 5 seconds), demonstrating Kafka's utility visually.</p>
 */
@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
// CORS est centralisé sur l'API Gateway : aucune réponse ne doit ajouter ici
// Access-Control-Allow-Origin (sinon le navigateur reçoit deux valeurs et bloque).
public class NotificationController {

    private final NotificationService notificationService;

    /**
     * GET /api/notifications?limit=20
     * Returns the latest notifications (default: last 20).
     */
    @GetMapping
    public ResponseEntity<List<Notification>> getLatest(
            @RequestParam(defaultValue = "20") int limit) {
        return ResponseEntity.ok(notificationService.getLatest(limit));
    }

    /**
     * GET /api/notifications/student/{studentId}
     * Returns all notifications for a specific student.
     */
    @GetMapping("/student/{studentId}")
    public ResponseEntity<List<Notification>> getByStudent(@PathVariable Long studentId) {
        return ResponseEntity.ok(notificationService.getByStudentId(studentId));
    }

    /**
     * GET /api/notifications/stream
     * Real-time Server-Sent Events (SSE) stream pushed whenever Kafka receives exam.graded.
     */
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream() {
        return notificationService.subscribe();
    }

    /**
     * GET /api/notifications/health
     * Simple health check showing notification count.
     */
    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        return ResponseEntity.ok(Map.of(
                "status", "UP",
                "service", "notification-service",
                "notificationCount", notificationService.getCount(),
                "kafka", Map.of("topic", "exam.graded", "groupId", "notification-group")
        ));
    }
}
