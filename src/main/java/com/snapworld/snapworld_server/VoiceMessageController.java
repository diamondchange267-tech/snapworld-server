
package com.snapworld.snapworld_server;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.Instant;

@RestController
@RequestMapping("/api/messages")
public class VoiceMessageController {

    private final JdbcTemplate jdbc;
    private final VoiceMessageUploadService uploadService;

    public VoiceMessageController(
            JdbcTemplate jdbc,
            VoiceMessageUploadService uploadService) {
        this.jdbc = jdbc;
        this.uploadService = uploadService;
    }

    @PostMapping(
            value = "/conversations/{conversationId}/voice",
            consumes = "multipart/form-data"
    )
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public VoiceMessageResponse sendVoiceMessage(
            @PathVariable long conversationId,
            @RequestPart("audio") MultipartFile audio,
            Authentication authentication) throws Exception {

        if (authentication == null ||
                !authentication.isAuthenticated() ||
                authentication.getName() == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Please sign in."
            );
        }

        Long userId = jdbc.query("""
                SELECT id FROM users
                WHERE LOWER(username) = LOWER(?)
                """,
                (rs, row) -> rs.getLong("id"),
                authentication.getName()
        ).stream().findFirst().orElseThrow(() ->
                new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "SNAPWORLD user not found."
                )
        );

        Integer membership = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM conversation_members
                WHERE conversation_id = ?
                  AND user_id = ?
                  AND deleted_at IS NULL
                """,
                Integer.class,
                conversationId,
                userId
        );

        if (membership == null || membership == 0) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "You are not a member of this conversation."
            );
        }

        // Upload only after confirming conversation membership.
        String audioUrl = uploadService.uploadVoice(audio);

        Long messageId = jdbc.queryForObject("""
                INSERT INTO conversation_messages
                    (conversation_id, sender_id, body,
                     message_type, created_at)
                VALUES (?, ?, ?, 'VOICE', CURRENT_TIMESTAMP)
                RETURNING id
                """,
                Long.class,
                conversationId,
                userId,
                audioUrl
        );

        jdbc.update("""
                UPDATE conversations
                SET updated_at = CURRENT_TIMESTAMP
                WHERE id = ?
                """,
                conversationId
        );

        Timestamp sentAt = jdbc.queryForObject("""
                SELECT created_at
                FROM conversation_messages
                WHERE id = ?
                """,
                Timestamp.class,
                messageId
        );

        return new VoiceMessageResponse(
                messageId,
                conversationId,
                authentication.getName(),
                audioUrl,
                "VOICE",
                sentAt.toInstant()
        );
    }

    public record VoiceMessageResponse(
            long id,
            long conversationId,
            String senderUsername,
            String audioUrl,
            String messageType,
            Instant sentAt
    ) {}
}
