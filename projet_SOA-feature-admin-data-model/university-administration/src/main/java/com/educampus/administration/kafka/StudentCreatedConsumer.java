package com.educampus.administration.kafka;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consumes {@code student.created} events from Kafka so new students created in
 * Academic Service are automatically synchronized into {@code administration_db}.
 */
@Component
@ConditionalOnProperty(name = "admin.kafka.enabled", havingValue = "true")
public class StudentCreatedConsumer {

    private static final Logger log = LoggerFactory.getLogger(StudentCreatedConsumer.class);

    private final JdbcTemplate jdbcTemplate;

    public StudentCreatedConsumer(@Autowired(required = false) JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @KafkaListener(topics = "student.created", groupId = "admin-group")
    public void onStudentCreated(StudentCreatedEvent event) {
        if (event == null || event.studentNumber() == null || jdbcTemplate == null) {
            return;
        }
        try {
            jdbcTemplate.update(
                    "INSERT INTO university_admin.students "
                            + "(student_id, first_name, last_name, email, status, current_academic_year, enrollment_year) "
                            + "VALUES (?, ?, ?, ?, 'ACTIVE'::university_admin.student_status, '2026-2027', 2026) "
                            + "ON CONFLICT (student_id) DO UPDATE SET "
                            + "first_name = EXCLUDED.first_name, last_name = EXCLUDED.last_name, email = EXCLUDED.email",
                    event.studentNumber(),
                    event.firstName() != null ? event.firstName() : "Étudiant",
                    event.lastName() != null ? event.lastName() : "EduCampus",
                    event.email() != null ? event.email() : event.studentNumber().toLowerCase() + "@educampus.tn"
            );
            log.info("Synchronized student {} into administration_db via Kafka student.created", event.studentNumber());
        } catch (Exception e) {
            log.warn("Failed to synchronize student {} into administration_db: {}", event.studentNumber(), e.getMessage());
        }
    }
}
