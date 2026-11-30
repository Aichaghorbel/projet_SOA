package com.educampus.notification.controller;

import com.educampus.notification.model.ExamGradedEvent;
import com.educampus.notification.model.Notification;
import com.educampus.notification.service.NotificationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(NotificationController.class)
@DisplayName("NotificationController — REST API Tests")
class NotificationControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private NotificationService notificationService;

    @Test
    @DisplayName("GET /api/notifications returns latest notifications")
    void testGetLatest() throws Exception {
        Notification n = Notification.from(new ExamGradedEvent(
                5L, 1L, 2L, 17.5, 20.0, "A", true, "2026-11-29T10:00:00Z", "smart-space-exam-service"
        ));
        when(notificationService.getLatest(20)).thenReturn(List.of(n));

        mockMvc.perform(get("/api/notifications"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].studentId").value(1))
                .andExpect(jsonPath("$[0].grade").value("A"))
                .andExpect(jsonPath("$[0].passed").value(true));
    }

    @Test
    @DisplayName("GET /api/notifications/health returns UP status and count")
    void testHealth() throws Exception {
        when(notificationService.getCount()).thenReturn(3);

        mockMvc.perform(get("/api/notifications/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.notificationCount").value(3));
    }
}
