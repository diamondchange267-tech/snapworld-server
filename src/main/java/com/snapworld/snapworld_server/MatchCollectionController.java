
package com.snapworld.snapworld_server;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.util.List;

@RestController
@RequestMapping("/api/match-collections")
public class MatchCollectionController {

    private final JdbcTemplate jdbcTemplate;
    private final SecureRandom random = new SecureRandom();

    private static final String ALPHABET =
            "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    public MatchCollectionController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    // CREATE A COLLECTION
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public CollectionResponse createCollection(
            @Valid @RequestBody CollectionRequest request,
            Authentication authentication) {

        requireAuthentication(authentication);

        if (request.matches() == null
                || request.matches().isEmpty()
                || request.matches().size() > 30) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A collection must contain between 1 and 30 matches."
            );
        }

        String username = authentication.getName();

        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM users WHERE LOWER(username) = LOWER(?)",
                Long.class,
                username
        );

        if (userId == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "User account not found."
            );
        }

        String title = request.title().trim();

        Long collectionId = null;
        String code = null;

        // Generate a unique reference code.
        for (int attempt = 0; attempt < 10; attempt++) {

            code = generateCode();

            Integer count = jdbcTemplate.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM match_collections
                    WHERE reference_code = ?
                    """,
                    Integer.class,
                    code
            );

            if (count != null && count == 0) {

                collectionId = jdbcTemplate.queryForObject(
                        """
                        INSERT INTO match_collections
                        (reference_code, title, created_by)
                        VALUES (?, ?, ?)
                        RETURNING id
                        """,
                        Long.class,
                        code,
                        title,
                        userId
                );

                break;
            }
        }

        if (collectionId == null || code == null) {
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Could not generate a unique collection reference."
            );
        }

        int order = 0;

        for (MatchItemRequest match : request.matches()) {

            if (match == null) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Invalid match information."
                );
            }

            String home = match.homeTeam().trim();
            String away = match.awayTeam().trim();

            if (home.equalsIgnoreCase(away)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Home and away teams must be different."
                );
            }

            jdbcTemplate.update(
                    """
                    INSERT INTO match_collection_items
                    (
                        collection_id,
                        match_id,
                        competition,
                        home_team,
                        away_team,
                        kickoff,
                        match_status,
                        score,
                        sort_order
                    )
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    collectionId,
                    clean(match.matchId()),
                    clean(match.competition()),
                    home,
                    away,
                    clean(match.kickoff()),
                    clean(match.status()),
                    clean(match.score()),
                    order++
            );
        }

        return getCollectionResponse(code, username);
    }

    // RETRIEVE A COLLECTION BY REFERENCE
    // Only the collection owner can retrieve it.
    @GetMapping("/{code}")
    public CollectionResponse retrieveCollection(
            @PathVariable String code,
            Authentication authentication) {

        requireAuthentication(authentication);

        if (code == null || code.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Reference code is required."
            );
        }

        return getCollectionResponse(
                code,
                authentication.getName()
        );
    }

    // GET THE LOGGED-IN USER'S COLLECTIONS
    @GetMapping("/mine")
    public List<CollectionSummary> getMyCollections(
            Authentication authentication) {

        requireAuthentication(authentication);

        return jdbcTemplate.query(
                """
                SELECT mc.reference_code,
                       mc.title,
                       mc.created_at,
                       COUNT(mi.id) AS match_count
                FROM match_collections mc
                LEFT JOIN match_collection_items mi
                    ON mi.collection_id = mc.id
                JOIN users u
                    ON u.id = mc.created_by
                WHERE LOWER(u.username) = LOWER(?)
                GROUP BY mc.id
                ORDER BY mc.created_at DESC
                LIMIT 100
                """,
                (rs, rowNum) -> new CollectionSummary(
                        rs.getString("reference_code"),
                        rs.getString("title"),
                        rs.getTimestamp("created_at")
                                .toInstant().toString(),
                        rs.getInt("match_count")
                ),
                authentication.getName()
        );
    }

    // LOAD A COLLECTION AND ITS MATCHES
    // The username condition enforces collection ownership.
    private CollectionResponse getCollectionResponse(
            String code,
            String username) {

        List<CollectionHeader> headers = jdbcTemplate.query(
                """
                SELECT mc.id,
                       mc.reference_code,
                       mc.title,
                       u.username
                FROM match_collections mc
                JOIN users u
                    ON u.id = mc.created_by
                WHERE UPPER(mc.reference_code) = UPPER(?)
                  AND LOWER(u.username) = LOWER(?)
                """,
                (rs, rowNum) -> new CollectionHeader(
                        rs.getLong("id"),
                        rs.getString("reference_code"),
                        rs.getString("title"),
                        rs.getString("username")
                ),
                code.trim(),
                username
        );

        if (headers.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Collection reference not found."
            );
        }

        CollectionHeader header = headers.get(0);

        List<MatchItemResponse> matches = jdbcTemplate.query(
                """
                SELECT match_id,
                       competition,
                       home_team,
                       away_team,
                       kickoff,
                       match_status,
                       score
                FROM match_collection_items
                WHERE collection_id = ?
                ORDER BY sort_order ASC, id ASC
                """,
                (rs, rowNum) -> new MatchItemResponse(
                        rs.getString("match_id"),
                        rs.getString("competition"),
                        rs.getString("home_team"),
                        rs.getString("away_team"),
                        rs.getString("kickoff"),
                        rs.getString("match_status"),
                        rs.getString("score")
                ),
                header.id()
        );

        return new CollectionResponse(
                header.code(),
                header.title(),
                header.username(),
                matches
        );
    }

    // AUTHENTICATION CHECK
    private void requireAuthentication(
            Authentication authentication) {

        if (authentication == null
                || !authentication.isAuthenticated()) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Please log in first."
            );
        }
    }

    // GENERATE UNIQUE COLLECTION CODE
    private String generateCode() {

        StringBuilder code = new StringBuilder("SW-COL-");

        for (int i = 0; i < 8; i++) {
            code.append(
                    ALPHABET.charAt(
                            random.nextInt(ALPHABET.length())
                    )
            );
        }

        return code.toString();
    }

    // CLEAN INPUT
    private String clean(String value) {
        return value == null ? "" : value.trim();
    }

    // REQUEST MODELS

    public record CollectionRequest(

            @NotBlank
            @Size(max = 120)
            String title,

            @NotNull
            @Size(min = 1, max = 30)
            List<@Valid MatchItemRequest> matches

    ) {}

    public record MatchItemRequest(

            @NotBlank
            @Size(max = 100)
            String matchId,

            @Size(max = 120)
            String competition,

            @NotBlank
            @Size(max = 100)
            String homeTeam,

            @NotBlank
            @Size(max = 100)
            String awayTeam,

            @Size(max = 80)
            String kickoff,

            @Size(max = 40)
            String status,

            @Size(max = 40)
            String score

    ) {}

    // RESPONSE MODELS

    public record MatchItemResponse(
            String matchId,
            String competition,
            String homeTeam,
            String awayTeam,
            String kickoff,
            String status,
            String score
    ) {}

    public record CollectionResponse(
            String code,
            String title,
            String username,
            List<MatchItemResponse> matches
    ) {}

    public record CollectionSummary(
            String code,
            String title,
            String createdAt,
            int matchCount
    ) {}

    private record CollectionHeader(
            Long id,
            String code,
            String title,
            String username
    ) {}
}