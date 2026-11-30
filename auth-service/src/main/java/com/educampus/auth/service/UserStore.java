package com.educampus.auth.service;

import com.educampus.auth.config.AuthProperties;
import com.educampus.auth.exception.UsernameAlreadyExistsException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * In-memory user store (dev). Passwords are BCrypt-hashed. The map is mutable so
 * that {@code POST /auth/register} can create new STUDENT accounts at runtime.
 * Re-registering an existing username is rejected with HTTP 409.
 */
@Component
public class UserStore {

    public record StoredUser(String username, String passwordHash, List<String> roles, String studentNumber) {
    }

    private final Map<String, StoredUser> users;
    private final PasswordEncoder encoder;
    private final String dummyHash;

    public UserStore(AuthProperties properties, PasswordEncoder encoder) {
        this.encoder = encoder;
        this.dummyHash = encoder.encode("dummy");
        this.users = new ConcurrentHashMap<>();
        properties.users().stream()
                .map(u -> new StoredUser(u.username(), encoder.encode(u.password()),
                        List.copyOf(u.roles()), u.studentNumber()))
                .forEach(u -> users.put(u.username(), u));
    }

    public Optional<StoredUser> authenticate(String username, String password) {
        StoredUser user = users.get(username);
        if (user == null) {
            encoder.matches(password, dummyHash); // similar response time for unknown users
            return Optional.empty();
        }
        return encoder.matches(password, user.passwordHash()) ? Optional.of(user) : Optional.empty();
    }

    /** Creates a new user. Self-registration always passes {@code ["STUDENT"]}. */
    public StoredUser register(String username, String rawPassword, List<String> roles) {
        // Un compte auto-inscrit n'a pas encore de dossier étudiant : academic-service
        // en créera un à la première consultation de /api/v1/students/me.
        StoredUser user = new StoredUser(username, encoder.encode(rawPassword), List.copyOf(roles), null);
        StoredUser existing = users.putIfAbsent(username, user);
        if (existing != null) {
            throw new UsernameAlreadyExistsException(username);
        }
        return user;
    }

    public boolean exists(String username) {
        return users.containsKey(username);
    }
}
