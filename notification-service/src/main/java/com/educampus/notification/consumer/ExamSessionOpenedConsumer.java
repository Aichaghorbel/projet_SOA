package com.educampus.notification.consumer;

import com.educampus.notification.model.ExamSessionOpenedEvent;
import com.educampus.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consumes {@code exam.session.opened} events and pushes a real notification
 * to the student whose exam session has just been opened by a teacher.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ExamSessionOpenedConsumer {

    private final NotificationService notificationService;

    @KafkaListener(
            topics = "exam.session.opened",
            groupId = "notification-session-opened-group",
            properties = "spring.json.value.default.type=com.educampus.notification.model.ExamSessionOpenedEvent"
    )
    public void onSessionOpened(ConsumerRecord<String, ExamSessionOpenedEvent> record) {
        ExamSessionOpenedEvent event = record.value();
        if (event == null) {
            return;
        }
        log.info("Kafka exam.session.opened topic={} partition={} offset={} session={} student={} endsAt={}",
                record.topic(), record.partition(), record.offset(),
                event.examSessionId(), event.studentId(), event.endsAt());
        notificationService.addFromSessionOpened(event);
    }
}
