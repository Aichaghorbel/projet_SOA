package com.educampus.analytics.kafka;

import com.educampus.analytics.model.ExamGradedEvent;
import com.educampus.analytics.service.AnalyticsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consumes {@code exam.graded} events from Kafka to update live exam analytics.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ExamGradedAnalyticsConsumer {

    private final AnalyticsService analyticsService;

    @KafkaListener(topics = "exam.graded", groupId = "analytics-group")
    public void onExamGraded(ExamGradedEvent event) {
        log.info("Kafka [exam.graded] -> analytics-service: session={}, exam={}, score={}/{}",
                event.examSessionId(), event.examId(), event.totalScore(), event.maxScore());
        analyticsService.recordEvent(event);
    }
}
