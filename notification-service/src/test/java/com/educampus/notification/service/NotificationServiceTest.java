package com.educampus.notification.service;

import com.educampus.notification.model.ExamGradedEvent;
import com.educampus.notification.model.ExamSessionOpenedEvent;
import com.educampus.notification.model.Notification;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("NotificationService — Unit Tests")
class NotificationServiceTest {

    private NotificationService notificationService;

    @BeforeEach
    void setUp() {
        notificationService = new NotificationService();
    }

    @Test
    @DisplayName("addFromEvent creates and stores notification newest-first")
    void testAddAndRetrieveLatest() {
        ExamGradedEvent e1 = new ExamGradedEvent(1L, 10L, 100L, 14.0, 20.0, "B", true, "2026-11-29T10:00:00Z", "smart-space-exam-service");
        ExamGradedEvent e2 = new ExamGradedEvent(2L, 20L, 100L, 8.0, 20.0, "F", false, "2026-11-29T10:05:00Z", "smart-space-exam-service");

        notificationService.addFromEvent(e1);
        notificationService.addFromEvent(e2);

        List<Notification> latest = notificationService.getLatest(10);
        assertThat(latest).hasSize(2);
        assertThat(latest.get(0).studentId()).isEqualTo(20L);
        assertThat(latest.get(0).passed()).isFalse();
        assertThat(latest.get(0).message()).contains("FAILED");
        assertThat(latest.get(1).studentId()).isEqualTo(10L);
        assertThat(latest.get(1).passed()).isTrue();
        assertThat(latest.get(1).message()).contains("PASSED");
    }

    @Test
    @DisplayName("getByStudentId filters notifications for the requested student")
    void testFilterByStudent() {
        notificationService.addFromEvent(new ExamGradedEvent(1L, 10L, 101L, 18.0, 20.0, "A", true, "2026-11-29T10:00:00Z", "smart-space-exam-service"));
        notificationService.addFromEvent(new ExamGradedEvent(2L, 99L, 102L, 12.0, 20.0, "C", true, "2026-11-29T10:01:00Z", "smart-space-exam-service"));

        List<Notification> student10 = notificationService.getByStudentId(10L);
        assertThat(student10).hasSize(1);
        assertThat(student10.get(0).examSessionId()).isEqualTo(1L);
        assertThat(notificationService.getCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("addFromSessionOpened stores a SESSION_OPENED notification for the student")
    void testSessionOpenedNotification() {
        var started = java.time.Instant.parse("2026-11-29T10:00:00Z");
        var ends = started.plusSeconds(1800);
        ExamSessionOpenedEvent event = new ExamSessionOpenedEvent(
                7L, 10L, 101L, "Examen SOA", 30,
                started, ends, "teacher", "smart-space-exam-service");

        Notification notification = notificationService.addFromSessionOpened(event);

        assertThat(notification.type()).isEqualTo("SESSION_OPENED");
        assertThat(notification.grade()).isEqualTo("OPEN");
        assertThat(notification.studentId()).isEqualTo(10L);
        assertThat(notification.message()).contains("session #7");
        assertThat(notificationService.getByStudentId(10L)).hasSize(1);
    }
}
