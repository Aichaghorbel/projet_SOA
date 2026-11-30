package com.educampus.notification.consumer;

import com.educampus.notification.model.ExamGradedEvent;
import com.educampus.notification.model.Notification;
import com.educampus.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Kafka consumer for the {@code exam.graded} topic.
 *
 * <p>Each message represents a completed exam session. The consumer:
 * <ol>
 *   <li>Deserializes the {@link ExamGradedEvent} from JSON</li>
 *   <li>Persists a {@link Notification} in the in-memory store</li>
 *   <li>Logs the event details for observability</li>
 * </ol>
 * </p>
 *
 * <p>Consumer group: {@code notification-group} — resets to earliest offset on first start
 * so no events are missed during the demo.</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ExamGradedConsumer {

    private final NotificationService notificationService;

    @KafkaListener(
            topics = "exam.graded",
            groupId = "notification-group",
            containerFactory = "kafkaListenerContainerFactory"
    )
    public void onExamGraded(ConsumerRecord<String, ExamGradedEvent> record) {
        ExamGradedEvent event = record.value();

        if (event == null) {
            log.warn("Received null ExamGradedEvent from topic=exam.graded partition={} offset={}",
                    record.partition(), record.offset());
            return;
        }

        log.info("⚡ Received ExamGradedEvent: topic={} partition={} offset={} " +
                        "| sessionId={} studentId={} examId={} grade={} score={}/{} passed={}",
                record.topic(), record.partition(), record.offset(),
                event.examSessionId(), event.studentId(), event.examId(),
                event.grade(), event.totalScore(), event.maxScore(), event.passed());

        Notification saved = notificationService.addFromEvent(event);

        log.info("✅ Notification stored: id={} message=\"{}\"", saved.id(), saved.message());
    }
}
