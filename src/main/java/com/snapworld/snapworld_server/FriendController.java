
package com.snapworld.snapworld_server;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/friends")
public class FriendController {

    private final JdbcTemplate jdbc;

    public FriendController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private long currentUser(Authentication auth) {
        if (auth == null || auth.getName() == null) {
            throw new ResponseStatusException(
                HttpStatus.UNAUTHORIZED, "Please log in again."
            );
        }

        Long id = jdbc.queryForObject(
            "SELECT id FROM users WHERE LOWER(username)=LOWER(?)",
            Long.class, auth.getName()
        );

        if (id == null) {
            throw new ResponseStatusException(
                HttpStatus.UNAUTHORIZED, "User account not found."
            );
        }

        return id;
    }

    // LOAD FRIENDS
    @GetMapping
    public List<Person> getFriends(Authentication auth) {
        long uid = currentUser(auth);

        String sql = """
            SELECT u.id, u.username, u.phone_number
            FROM friendships f
            JOIN users u ON u.id =
                CASE WHEN f.user_one_id = ? 
                     THEN f.user_two_id ELSE f.user_one_id END
            WHERE f.user_one_id = ? OR f.user_two_id = ?
            ORDER BY u.username
            """;

        return jdbc.query(sql, (rs, n) -> new Person(
            rs.getLong("id"),
            rs.getString("username"),
            rs.getString("phone_number"),
            "FRIENDS"
        ), uid, uid, uid);
    }

    // LOAD INCOMING REQUESTS
    @GetMapping("/requests")
    public List<Person> getRequests(Authentication auth) {
        long uid = currentUser(auth);

        String sql = """
            SELECT r.id AS request_id,
                   u.id AS user_id,
                   u.username,
                   u.phone_number
            FROM friend_requests r
            JOIN users u ON u.id = r.requester_id
            WHERE r.recipient_id = ?
              AND r.status = 'PENDING'
            ORDER BY r.created_at DESC
            """;

        return jdbc.query(sql, (rs, n) -> new Person(
            rs.getLong("request_id"),
            rs.getString("username"),
            rs.getString("phone_number"),
            "PENDING"
        ), uid);
    }

    // SEARCH MEMBERS
    @GetMapping("/search")
    public List<Person> search(
            @RequestParam("q") String query,
            Authentication auth) {

        long uid = currentUser(auth);
        String q = query == null ? "" : query.trim();

        if (q.isBlank() || q.length() > 100) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Enter a username to search."
            );
        }

        String sql = """
            SELECT id, username, phone_number
            FROM users
            WHERE id <> ?
              AND LOWER(username) LIKE LOWER(?)
            ORDER BY username
            LIMIT 30
            """;

        return jdbc.query(sql, (rs, n) -> new Person(
            rs.getLong("id"),
            rs.getString("username"),
            rs.getString("phone_number"),
            "SNAPWORLD"
        ), uid, "%" + q + "%");
    }

    // SEND FRIEND REQUEST
    @PostMapping("/request")
    @Transactional
    public Map<String, Object> sendRequest(
            @Valid @RequestBody FriendRequest body,
            Authentication auth) {

        long sender = currentUser(auth);
        String username = body.username().trim();

        Long recipient = jdbc.queryForObject(
            "SELECT id FROM users WHERE LOWER(username)=LOWER(?)",
            Long.class, username
        );

        if (recipient == null) {
            throw new ResponseStatusException(
                HttpStatus.NOT_FOUND, "SNAPWORLD member not found."
            );
        }

        if (sender == recipient) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "You cannot send a request to yourself."
            );
        }

        Integer existingFriend = jdbc.queryForObject("""
            SELECT COUNT(*) FROM friendships
            WHERE user_one_id = LEAST(?, ?)
              AND user_two_id = GREATEST(?, ?)
            """, Integer.class, sender, recipient, sender, recipient);

        if (existingFriend != null && existingFriend > 0) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT, "You are already friends."
            );
        }

        Integer pending = jdbc.queryForObject("""
            SELECT COUNT(*) FROM friend_requests
            WHERE status = 'PENDING'
              AND (
                (requester_id = ? AND recipient_id = ?)
                OR
                (requester_id = ? AND recipient_id = ?)
              )
            """, Integer.class, sender, recipient, recipient, sender);

        if (pending != null && pending > 0) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "A pending friend request already exists."
            );
        }

        jdbc.update("""
            INSERT INTO friend_requests
                (requester_id, recipient_id, status)
            VALUES (?, ?, 'PENDING')
            """, sender, recipient);

        return Map.of("success", true, "message",
                      "Friend request sent.");
    }

    // ACCEPT REQUEST
    @PostMapping("/requests/{id}/accept")
    @Transactional
    public Map<String, Object> acceptRequest(
            @PathVariable long id,
            Authentication auth) {

        long uid = currentUser(auth);

        List<Long> requesters = jdbc.query("""
            SELECT requester_id
            FROM friend_requests
            WHERE id = ?
              AND recipient_id = ?
              AND status = 'PENDING'
            FOR UPDATE
            """, (rs, n) -> rs.getLong("requester_id"), id, uid);

        if (requesters.isEmpty()) {
            throw new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "Pending friend request not found."
            );
        }

        long requester = requesters.get(0);

        jdbc.update("""
            UPDATE friend_requests
            SET status = 'ACCEPTED',
                responded_at = CURRENT_TIMESTAMP
            WHERE id = ?
            """, id);

        jdbc.update("""
            INSERT INTO friendships (user_one_id, user_two_id)
            VALUES (LEAST(?, ?), GREATEST(?, ?))
            ON CONFLICT (user_one_id, user_two_id) DO NOTHING
            """, uid, requester, uid, requester);

        return Map.of("success", true, "message",
                      "Friend request accepted.");
    }

    // DECLINE REQUEST
    @PostMapping("/requests/{id}/decline")
    public Map<String, Object> declineRequest(
            @PathVariable long id,
            Authentication auth) {

        long uid = currentUser(auth);

        int updated = jdbc.update("""
            UPDATE friend_requests
            SET status = 'DECLINED',
                responded_at = CURRENT_TIMESTAMP
            WHERE id = ?
              AND recipient_id = ?
              AND status = 'PENDING'
            """, id, uid);

        if (updated == 0) {
            throw new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "Pending friend request not found."
            );
        }

        return Map.of("success", true, "message",
                      "Friend request declined.");
    }

    public record FriendRequest(
        @NotBlank
        @Size(max = 100)
        String username
    ) {}

    public record Person(
        Long id,
        String username,
        String phoneNumber,
        String status
    ) {}
}
