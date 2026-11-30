
package com.snapworld.snapworld_server;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/messages")
public class MessageController {

    private final JdbcTemplate jdbcTemplate;

    public MessageController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    // SEND MESSAGE
    @PostMapping
    public MessageResponse sendMessage(
            @Valid @RequestBody MessageRequest request,
            Authentication authentication) {

        String senderUsername = authentication.getName();
        String receiverUsername = request.receiverUsername().trim();

        Integer receiverExists = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM users
                WHERE LOWER(username) = LOWER(?)
                """,
                Integer.class,
                receiverUsername
        );

        if (receiverExists == null || receiverExists == 0) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Receiver account was not found."
            );
        }

        String sql = """
            INSERT INTO messages
                (sender_username, receiver_username, message_text)
            VALUES (?, ?, ?)
            RETURNING id, sender_username, receiver_username,
                      message_text, sent_at
            """;

        return jdbcTemplate.queryForObject(
                sql,
                (rs, rowNum) -> new MessageResponse(
                        rs.getLong("id"),
                        rs.getString("sender_username"),
                        rs.getString("receiver_username"),
                        rs.getString("message_text"),
                        rs.getObject("sent_at", OffsetDateTime.class)
                ),
                senderUsername,
                receiverUsername,
                request.messageText().trim()
        );
    }

    // GET CONVERSATION
    @GetMapping
    public List<MessageResponse> getMessages(
            @RequestParam String otherUsername,
            Authentication authentication) {

        String currentUsername = authentication.getName();
        String other = otherUsername.trim();

        String sql = """
            SELECT id, sender_username, receiver_username,
                   message_text, sent_at
            FROM messages
            WHERE
                (LOWER(sender_username) = LOWER(?)
                 AND LOWER(receiver_username) = LOWER(?))
                OR
                (LOWER(sender_username) = LOWER(?)
                 AND LOWER(receiver_username) = LOWER(?))
            ORDER BY sent_at ASC, id ASC
            LIMIT 200
            """;

        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new MessageResponse(
                        rs.getLong("id"),
                        rs.getString("sender_username"),
                        rs.getString("receiver_username"),
                        rs.getString("message_text"),
                        rs.getObject("sent_at", OffsetDateTime.class)
                ),
                currentUsername,
                other,
                other,
                currentUsername
        );
    }

    public record MessageRequest(
            @NotBlank
            @Size(max = 100)
            String receiverUsername,

            @NotBlank
            @Size(max = 5000)
            String messageText
    ) {}

    public record MessageResponse(
            Long id,
            String senderUsername,
            String receiverUsername,
            String messageText,
            OffsetDateTime sentAt
    ) {}
}
