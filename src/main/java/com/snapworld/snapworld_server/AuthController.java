
package com.snapworld.snapworld_server;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final SecureRandom random = new SecureRandom();

    public AuthController(
            JdbcTemplate jdbc,
            PasswordEncoder passwordEncoder) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
    }

    // REGISTER ACCOUNT
    @PostMapping("/register")
    public ResponseEntity<?> register(
            @Valid @RequestBody RegisterRequest request) {

        String username = request.username().trim();
        String email = request.email().trim().toLowerCase();
        String phone = request.phoneNumber().trim();

        try {
            Integer existing = jdbc.queryForObject(
                    """
                    SELECT COUNT(*) FROM users
                    WHERE LOWER(username) = LOWER(?)
                       OR LOWER(email) = LOWER(?)
                       OR phone_number = ?
                    """,
                    Integer.class, username, email, phone);

            if (existing != null && existing > 0) {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of(
                                "success", false,
                                "message", "Username, email or phone number is already registered."
                        ));
            }

            jdbc.update(
                    """
                    INSERT INTO users
                    (username, email, password_hash, phone_number)
                    VALUES (?, ?, ?, ?)
                    """,
                    username,
                    email,
                    passwordEncoder.encode(request.password()),
                    phone
            );

            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of(
                            "success", true,
                            "message", "SNAPWORLD account created successfully."
                    ));

        } catch (Exception ex) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of(
                            "success", false,
                            "message", "Registration could not be completed."
                    ));
        }
    }

    // LOGIN
    @PostMapping("/login")
    public ResponseEntity<?> login(
            @Valid @RequestBody LoginRequest request) {

        String identifier = request.usernameOrEmail().trim();

        try {
            var users = jdbc.query(
                    """
                    SELECT id, username, email, password_hash
                    FROM users
                    WHERE LOWER(username) = LOWER(?)
                       OR LOWER(email) = LOWER(?)
                    """,
                    (rs, row) -> new UserRecord(
                            rs.getLong("id"),
                            rs.getString("username"),
                            rs.getString("email"),
                            rs.getString("password_hash")
                    ),
                    identifier, identifier
            );

            if (users.isEmpty() ||
                    !passwordEncoder.matches(
                            request.password(),
                            users.get(0).passwordHash())) {

                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(Map.of(
                                "success", false,
                                "message", "Incorrect username/email or password."
                        ));
            }

            UserRecord user = users.get(0);

            // Create a random session token.
            byte[] bytes = new byte[32];
            random.nextBytes(bytes);

            String token = HexFormat.of().formatHex(bytes);
            String tokenHash = sha256(token);

            OffsetDateTime expiresAt =
                    OffsetDateTime.now().plusDays(7);

            jdbc.update(
                    """
                    INSERT INTO user_sessions
                    (user_id, token_hash, expires_at)
                    VALUES (?, ?, ?)
                    """,
                    user.id(), tokenHash, expiresAt
            );

            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "message", "Login successful.",
                    "token", token,
                    "tokenType", "Bearer",
                    "expiresAt", expiresAt.toString(),
                    "username", user.username(),
                    "email", user.email()
            ));

        } catch (Exception ex) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of(
                            "success", false,
                            "message", "Login could not be completed."
                    ));
        }
    }

    // LOGOUT
    @PostMapping("/logout")
    public ResponseEntity<?> logout(
            @RequestHeader(
                    value = "Authorization",
                    required = false) String authorization) {

        if (authorization == null ||
                !authorization.startsWith("Bearer ")) {
            return ResponseEntity.badRequest()
                    .body(Map.of(
                            "success", false,
                            "message", "No login token supplied."
                    ));
        }

        String token = authorization.substring(7).trim();

        try {
            jdbc.update(
                    "DELETE FROM user_sessions WHERE token_hash = ?",
                    sha256(token)
            );

            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "message", "Logged out successfully."
            ));

        } catch (Exception ex) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of(
                            "success", false,
                            "message", "Logout could not be completed."
                    ));
        }
    }

    private String sha256(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));

            return HexFormat.of().formatHex(hash);

        } catch (Exception ex) {
            throw new IllegalStateException("Could not process session token.");
        }
    }

    public record RegisterRequest(
            @NotBlank
            @Size(min = 3, max = 100)
            String username,

            @NotBlank
            @Email
            @Size(max = 254)
            String email,

            @NotBlank
            @Pattern(regexp = "^\\+?[0-9]{7,20}$")
            String phoneNumber,

            @NotBlank
            @Size(min = 8, max = 72)
            String password
    ) {}

    public record LoginRequest(
            @NotBlank
            String usernameOrEmail,

            @NotBlank
            String password
    ) {}

    private record UserRecord(
            Long id,
            String username,
            String email,
            String passwordHash
    ) {}
}
