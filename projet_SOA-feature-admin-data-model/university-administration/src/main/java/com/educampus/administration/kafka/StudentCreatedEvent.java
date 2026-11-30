package com.educampus.administration.kafka;

import java.time.Instant;

/**
 * Event emitted on topic {@code student.created} when Academic Service registers a student.
 */
public record StudentCreatedEvent(
        Long id,
        String studentNumber,
        String firstName,
        String lastName,
        String email,
        Integer level,
        String program,
        Instant createdAt
) {}
