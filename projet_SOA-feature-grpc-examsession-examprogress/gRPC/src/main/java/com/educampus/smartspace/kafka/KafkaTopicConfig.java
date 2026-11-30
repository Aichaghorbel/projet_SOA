package com.educampus.smartspace.kafka;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Kafka topic declarations.
 * Spring Boot auto-creates these topics via KafkaAdmin if they don't exist yet.
 * Cloud-native: single partition, single replica for local Docker Compose.
 * Scale up partitions/replicas in a production environment.
 */
@Configuration
public class KafkaTopicConfig {

    /** Topic published when a student completes an exam session. */
    @Bean
    public NewTopic examGradedTopic() {
        return TopicBuilder.name("exam.graded")
                .partitions(1)
                .replicas(1)
                .build();
    }

    /** Topic published when a teacher opens a session for a student. */
    @Bean
    public NewTopic examSessionOpenedTopic() {
        return TopicBuilder.name("exam.session.opened")
                .partitions(1)
                .replicas(1)
                .build();
    }
}
