
package com.snapworld.snapworld_server;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.util.List;

@RestController
@RequestMapping("/api/matches")
public class MatchController {

    private final JdbcTemplate jdbcTemplate;
    private final SecureRandom random = new SecureRandom();

    private static final String ALPHABET =
            "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    public MatchController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    // GENERATE A MATCH REFERENCE
    @PostMapping("/references")
    public MatchReferenceResponse createReference(
            @Valid @RequestBody MatchRequest request,
            Authentication authentication) {

        String home = request.homeTeam().trim();
        String away = request.awayTeam().trim();

        if (home.equalsIgnoreCase(away)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "The two teams must be different."
            );
        }

        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM users WHERE LOWER(username) = LOWER(?)",
                Long.class,
                authentication.getName()
        );

        if (userId == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "User account not found."
            );
        }

        for (int attempt = 0; attempt < 5; attempt++) {

            String reference = generateReference();

            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM match_references WHERE reference_code = ?",
                    Integer.class,
                    reference
            );

            if (count != null && count > 0) {
                continue;
            }

            jdbcTemplate.update("""
                    INSERT INTO match_references
                    (reference_code, home_team, away_team, created_by)
                    VALUES (?, ?, ?, ?)
                    """,
                    reference,
                    home,
                    away,
                    userId
            );

            return new MatchReferenceResponse(
                    reference,
                    home,
                    away,
                    "CREATED"
            );
        }

        throw new ResponseStatusException(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Could not generate a unique match reference."
        );
    }

    // GET REFERENCES BELONGING TO THE LOGGED-IN USER
    @GetMapping("/references")
    public List<MatchReferenceResponse> getMyReferences(
            Authentication authentication) {

        return jdbcTemplate.query("""
                SELECT reference_code, home_team, away_team
                FROM match_references
                WHERE created_by = (
                    SELECT id FROM users
                    WHERE LOWER(username) = LOWER(?)
                )
                ORDER BY created_at DESC
                LIMIT 100
                """,
                (rs, rowNum) -> new MatchReferenceResponse(
                        rs.getString("reference_code"),
                        rs.getString("home_team"),
                        rs.getString("away_team"),
                        "CREATED"
                ),
                authentication.getName()
        );
    }

    private String generateReference() {

        StringBuilder code = new StringBuilder("SW-MATCH-");

        for (int i = 0; i < 8; i++) {
            code.append(
                    ALPHABET.charAt(
                            random.nextInt(ALPHABET.length())
                    )
            );
        }

        return code.toString();
    }

    public record MatchRequest(
            @NotBlank
            @Size(max = 100)
            String homeTeam,

            @NotBlank
            @Size(max = 100)
            String awayTeam
    ) {}

    public record MatchReferenceResponse(
            String referenceCode,
            String homeTeam,
            String awayTeam,
            String status
    ) {}
}
