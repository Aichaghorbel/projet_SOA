package com.educampus.notification;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * EduCampus Notification Service
 *
 * <p>Consumes {@code exam.graded} Kafka events published by the Smart Space & Exam gRPC service
 * and exposes a REST API so the frontend can poll for exam grade notifications.</p>
 *
 * <p><strong>Flow:</strong>
 * <pre>
 *   ExamService (gRPC) → Kafka:exam.graded → ExamGradedConsumer → NotificationService
 *                                                                       ↓
 *   Angular frontend ← GET /api/notifications ← NotificationController
 * </pre>
 * </p>
 */
@SpringBootApplication
@EnableScheduling
public class NotificationApplication {
    public static void main(String[] args) {
        SpringApplication.run(NotificationApplication.class, args);
    }
}
