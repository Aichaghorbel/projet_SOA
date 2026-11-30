package com.educampus.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Self-registration payload. The {@code roles} field is accepted for API
 * compatibility with the frontend but deliberately ignored by the controller:
 * a public registration can never grant ADMIN or TEACHER privileges.
 */
public record RegisterRequest(
        @NotBlank @Size(min = 3, max = 64) String username,
        @NotBlank @Size(min = 6, max = 128) String password,
        List<String> roles) {
}
