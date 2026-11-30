package com.educampus.auth.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "auth")
public record AuthProperties(Jwt jwt, List<User> users) {

    public record Jwt(String secret, long expirationMinutes) {
    }

    /** {@code studentNumber} rattache un compte à un dossier étudiant (claim JWT + header gateway). */
    public record User(String username, String password, List<String> roles, String studentNumber) {
    }
}