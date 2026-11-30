
package com.snapworld.snapworld_server;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/reference-codes")
public class ReferenceCodeController {

    private final JdbcTemplate jdbcTemplate;
    private final SecureRandom random = new SecureRandom();

    private static final String CHARACTERS =
            "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    public ReferenceCodeController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    // GENERATE A NEW INVITATION CODE
    @PostMapping("/generate")
    public ResponseEntity<?> generateCode(java.security.Principal principal) {

        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false,
                            "message", "Please log in first."));
        }

        try {
            Long userId = findUserId(principal.getName());

            if (userId == null) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(Map.of("success", false,
                                "message", "SNAPWORLD user not found."));
            }

            String code = createCode();
            String hash = hashCode(code);

            jdbcTemplate.update(
                    """
                    INSERT INTO reference_codes
                    (code_hash, created_by, expires_at)
                    VALUES (?, ?, CURRENT_TIMESTAMP + INTERVAL '7 days')
                    """,
                    hash, userId
            );

            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "referenceCode", code,
                    "expiresInDays", 7,
                    "message", "Reference code created successfully."
            ));

        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("success", false,
                            "message", "Could not generate reference code."));
        }
    }

    // CHECK WHETHER A CODE IS VALID
    @PostMapping("/verify")
    public ResponseEntity<?> verifyCode(
            @RequestBody CodeRequest request,
            java.security.Principal principal) {

        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false,
                            "message", "Please log in first."));
        }

        if (request == null || !validInput(request.code())) {
            return ResponseEntity.badRequest()
                    .body(Map.of("success", false,
                            "message", "Enter a valid reference code."));
        }

        String hash = hashCode(request.code());

        Integer count = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM reference_codes
                WHERE code_hash = ?
                  AND redeemed_at IS NULL
                  AND expires_at > CURRENT_TIMESTAMP
                """,
                Integer.class,
                hash
        );

        boolean valid = count != null && count > 0;

        return ResponseEntity.ok(Map.of(
                "success", true,
                "valid", valid,
                "message", valid
                        ? "Reference code is available."
                        : "Invalid, expired, or already redeemed code."
        ));
    }

    // REDEEM A CODE - ONLY ONCE
    @PostMapping("/redeem")
    @Transactional
    public ResponseEntity<?> redeemCode(
            @RequestBody CodeRequest request,
            java.security.Principal principal) {

        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("success", false,
                            "message", "Please log in first."));
        }

        if (request == null || !validInput(request.code())) {
            return ResponseEntity.badRequest()
                    .body(Map.of("success", false,
                            "message", "Enter a valid reference code."));
        }

        Long redeemerId = findUserId(principal.getName());

        if (redeemerId == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("success", false,
                            "message", "SNAPWORLD user not found."));
        }

        String hash = hashCode(request.code());

        Optional<Long> ownerId = jdbcTemplate.query(
                """
                UPDATE reference_codes
                SET redeemed_by = ?,
                    redeemed_at = CURRENT_TIMESTAMP
                WHERE code_hash = ?
                  AND redeemed_at IS NULL
                  AND expires_at > CURRENT_TIMESTAMP
                  AND created_by <> ?
                RETURNING created_by
                """,
                rs -> rs.next()
                        ? Optional.of(rs.getLong("created_by"))
                        : Optional.empty(),
                redeemerId, hash, redeemerId
        );

        if (ownerId.isEmpty()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("success", false,
                            "message",
                            "Code is invalid, expired, already used, or belongs to you."));
        }

        return ResponseEntity.ok(Map.of(
                "success", true,
                "message", "Reference code redeemed successfully.",
                "inviterUserId", ownerId.get()
        ));
    }

    private Long findUserId(String username) {
        return jdbcTemplate.query(
                "SELECT id FROM users WHERE LOWER(username) = LOWER(?)",
                rs -> rs.next() ? rs.getLong("id") : null,
                username
        );
    }

    private String createCode() {
        StringBuilder code = new StringBuilder("SNAP-");

        for (int i = 0; i < 10; i++) {
            code.append(CHARACTERS.charAt(
                    random.nextInt(CHARACTERS.length())
            ));
        }

        return code.toString();
    }

    private String hashCode(String code) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");

            byte[] bytes = digest.digest(
                    code.trim().toUpperCase()
                            .getBytes(StandardCharsets.UTF_8)
            );

            return HexFormat.of().formatHex(bytes);

        } catch (Exception e) {
            throw new IllegalStateException("Could not hash code.", e);
        }
    }

    private boolean validInput(String code) {
        return code != null &&
                code.trim().matches("(?i)^SNAP-[A-HJ-NP-Z2-9]{10}$");
    }

    public record CodeRequest(String code) {
    }
}
