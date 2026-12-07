
package com.snapworld.snapworld_server;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Date;
import java.util.Map;

@RestController
@RequestMapping("/api/calls")
public class CallController {

    private final JdbcTemplate jdbc;
    private final String liveKitUrl;
    private final String liveKitApiKey;
    private final String liveKitApiSecret;

    public CallController(
            JdbcTemplate jdbc,
            @Value("${LIVEKIT_URL:}") String liveKitUrl,
            @Value("${LIVEKIT_API_KEY:}") String liveKitApiKey,
            @Value("${LIVEKIT_API_SECRET:}") String liveKitApiSecret) {

        this.jdbc = jdbc;
        this.liveKitUrl = liveKitUrl;
        this.liveKitApiKey = liveKitApiKey;
        this.liveKitApiSecret = liveKitApiSecret;
    }

    @PostMapping("/token")
    public CallTokenResponse createToken(
            @Valid @RequestBody CallTokenRequest request,
            Authentication authentication) {

        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication.getName() == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Please sign in to SNAPWORLD."
            );
        }

        if (liveKitUrl.isBlank()
                || liveKitApiKey.isBlank()
                || liveKitApiSecret.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "SNAPWORLD calling is not configured."
            );
        }

        String username = authentication.getName();

        var users = jdbc.query("""
                SELECT id
                FROM users
                WHERE LOWER(username) = LOWER(?)
                """,
                (rs, row) -> rs.getLong("id"),
                username
        );

        if (users.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "SNAPWORLD account was not found."
            );
        }

        long userId = users.get(0);
        long conversationId = request.conversationId();

        Integer membership = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM conversations c
                JOIN conversation_members cm
                  ON cm.conversation_id = c.id
                WHERE c.id = ?
                  AND cm.user_id = ?
                  AND cm.deleted_at IS NULL
                """,
                Integer.class,
                conversationId,
                userId
        );

        if (membership == null || membership == 0) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "You are not an active member of this conversation."
            );
        }

        // Opaque room name; do not expose usernames or email addresses.
        String roomName =
                "snapworld-conversation-" + conversationId;

        // Opaque participant identity.
        String participantIdentity =
                "sw-user-" + userId;

        Instant issuedAt = Instant.now();
        Instant expiresAt = issuedAt.plusSeconds(600);

        try {
            Algorithm algorithm =
                    Algorithm.HMAC256(liveKitApiSecret);

            String token = JWT.create()
                    .withIssuer(liveKitApiKey)
                    .withSubject(participantIdentity)
                    .withIssuedAt(Date.from(issuedAt))
                    .withNotBefore(Date.from(issuedAt.minusSeconds(5)))
                    .withExpiresAt(Date.from(expiresAt))
                    .withClaim("video", Map.of(
                            "room", roomName,
                            "roomJoin", true,
                            "canPublish", true,
                            "canSubscribe", true
                    ))
                    .sign(algorithm);

            return new CallTokenResponse(
                    liveKitUrl,
                    roomName,
                    token,
                    expiresAt.toString()
            );

        } catch (Exception exception) {
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Could not create the calling token."
            );
        }
    }

    public record CallTokenRequest(
            @Positive long conversationId
    ) {}

    public record CallTokenResponse(
            String serverUrl,
            String roomName,
            String token,
            String expiresAt
    ) {}
}
