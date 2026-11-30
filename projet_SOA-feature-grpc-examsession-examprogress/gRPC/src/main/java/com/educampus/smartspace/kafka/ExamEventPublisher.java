package com.educampus.smartspace.kafka;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

import java.util.concurrent.CompletableFuture;

/**
 * Publishes {@link ExamGradedEvent} to the Kafka topic {@code exam.graded}.
 *
 * <p>Uses async send with callback logging — the gRPC response is NOT held
 * waiting for Kafka acknowledgement (fire-and-forget with observability).</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ExamEventPublisher {

    static final String TOPIC = "exam.graded";
    static final String SESSION_OPENED_TOPIC = "exam.session.opened";

    private final KafkaTemplate<String, Object> kafkaTemplate;

    /**
     * Publishes an exam-graded event asynchronously.
     *
     * @param event the graded-exam event to publish
     */
    public void publishExamGraded(ExamGradedEvent event) {
        // Key = studentId (string) → ensures all events for a student land on the same partition
        String key = String.valueOf(event.studentId());

        CompletableFuture<SendResult<String, Object>> future =
                kafkaTemplate.send(TOPIC, key, event);

        future.whenComplete((result, ex) -> {
            if (ex != null) {
                log.error("Failed to publish ExamGradedEvent to topic={} key={}: {}",
                        TOPIC, key, ex.getMessage(), ex);
            } else {
                log.info("Published ExamGradedEvent → topic={}, partition={}, offset={}, key={}, grade={}",
                        TOPIC,
                        result.getRecordMetadata().partition(),
                        result.getRecordMetadata().offset(),
                        key,
                        event.grade());
            }
        });
    }

    /**
     * Publishes the "session opened" event asynchronously. Key = studentId so
     * all exam lifecycle events of one student keep their relative order.
     */
    public void publishSessionOpened(ExamSessionOpenedEvent event) {
        String key = String.valueOf(event.studentId());
        CompletableFuture<SendResult<String, Object>> future =
                kafkaTemplate.send(SESSION_OPENED_TOPIC, key, event);
        future.whenComplete((result, ex) -> {
            if (ex != null) {
                log.error("Failed to publish ExamSessionOpenedEvent to topic={} key={}: {}",
                        SESSION_OPENED_TOPIC, key, ex.getMessage(), ex);
            } else {
                log.info("Published ExamSessionOpenedEvent → topic={}, partition={}, offset={}, session={}",
                        SESSION_OPENED_TOPIC,
                        result.getRecordMetadata().partition(),
                        result.getRecordMetadata().offset(),
                        event.examSessionId());
            }
        });
    }
}
