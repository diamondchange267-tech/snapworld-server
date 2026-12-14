package com.snapworld.snapworld_server;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/social")
public class SocialController {

    private final JdbcTemplate jdbc;

    public SocialController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // FOLLOWERS / FOLLOWING -------------------------------------------------

    @PostMapping("/users/{username}/follow")
    @Transactional
    public Map<String, Object> follow(
            @PathVariable String username,
            Authentication authentication) {

        long actorId = currentUserId(authentication);
        long targetId = findUserId(username);
        if (actorId == targetId) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "You cannot follow your own account.");
        }

        int inserted = jdbc.update(
                "INSERT INTO follows (follower_id, following_id) VALUES (?, ?) " +
                        "ON CONFLICT (follower_id, following_id) DO NOTHING",
                actorId, targetId);

        if (inserted == 1) {
            createNotification(targetId, actorId, "FOLLOW", null, null);
        }

        return Map.of("success", true, "following", true,
                "followerCount", count("SELECT COUNT(*) FROM follows WHERE following_id = ?", targetId));
    }

    @DeleteMapping("/users/{username}/follow")
    @Transactional
    public Map<String, Object> unfollow(
            @PathVariable String username,
            Authentication authentication) {

        long actorId = currentUserId(authentication);
        long targetId = findUserId(username);
        if (actorId == targetId) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "You cannot unfollow your own account.");
        }

        jdbc.update("DELETE FROM follows WHERE follower_id = ? AND following_id = ?",
                actorId, targetId);

        return Map.of("success", true, "following", false,
                "followerCount", count("SELECT COUNT(*) FROM follows WHERE following_id = ?", targetId));
    }

    @GetMapping("/users/{username}/followers")
    public List<Map<String, Object>> getFollowers(
            @PathVariable String username,
            Authentication authentication) {

        currentUserId(authentication);
        long targetId = findUserId(username);
        return jdbc.query(
                "SELECT u.id, u.username, f.created_at " +
                        "FROM follows f JOIN users u ON u.id = f.follower_id " +
                        "WHERE f.following_id = ? ORDER BY f.created_at DESC",
                (rs, row) -> personRow(rs), targetId);
    }

    @GetMapping("/users/{username}/following")
    public List<Map<String, Object>> getFollowing(
            @PathVariable String username,
            Authentication authentication) {

        currentUserId(authentication);
        long targetId = findUserId(username);
        return jdbc.query(
                "SELECT u.id, u.username, f.created_at " +
                        "FROM follows f JOIN users u ON u.id = f.following_id " +
                        "WHERE f.follower_id = ? ORDER BY f.created_at DESC",
                (rs, row) -> personRow(rs), targetId);
    }

    @GetMapping("/users/{username}/stats")
    public Map<String, Object> getProfileStats(
            @PathVariable String username,
            Authentication authentication) {

        long viewerId = currentUserId(authentication);
        long targetId = findUserId(username);
        String canonicalUsername = jdbc.queryForObject(
                "SELECT username FROM users WHERE id = ?", String.class, targetId);

        long followers = count("SELECT COUNT(*) FROM follows WHERE following_id = ?", targetId);
        long following = count("SELECT COUNT(*) FROM follows WHERE follower_id = ?", targetId);
        long videos = count("SELECT COUNT(*) FROM videos WHERE LOWER(username) = LOWER(?)",
                canonicalUsername);
        boolean isFollowing = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM follows WHERE follower_id = ? AND following_id = ?)",
                Boolean.class, viewerId, targetId);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", true);
        result.put("id", targetId);
        result.put("username", canonicalUsername);
        result.put("followerCount", followers);
        result.put("followingCount", following);
        result.put("videoCount", videos);
        result.put("isFollowing", isFollowing);
        return result;
    }

    // VIDEO LIKES ----------------------------------------------------------

    @GetMapping("/videos/{videoId}/engagement")
    public Map<String, Object> getEngagement(
            @PathVariable long videoId,
            Authentication authentication) {

        long viewerId = currentUserId(authentication);
        requireVideo(videoId);
        long likes = count("SELECT COUNT(*) FROM video_likes WHERE video_id = ?", videoId);
        long comments = count("SELECT COUNT(*) FROM video_comments WHERE video_id = ?", videoId);
        Boolean liked = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM video_likes WHERE video_id = ? AND user_id = ?)",
                Boolean.class, videoId, viewerId);
        return Map.of("success", true, "videoId", videoId,
                "likesCount", likes, "commentsCount", comments, "likedByMe", Boolean.TRUE.equals(liked));
    }

    @PostMapping("/videos/{videoId}/like")
    @Transactional
    public Map<String, Object> likeVideo(
            @PathVariable long videoId,
            Authentication authentication) {

        long actorId = currentUserId(authentication);
        long ownerId = requireVideo(videoId);
        int inserted = jdbc.update(
                "INSERT INTO video_likes (video_id, user_id) VALUES (?, ?) " +
                        "ON CONFLICT (video_id, user_id) DO NOTHING",
                videoId, actorId);
        if (inserted == 1) {
            createNotification(ownerId, actorId, "LIKE", videoId, null);
        }
        return Map.of("success", true, "liked", true,
                "likesCount", count("SELECT COUNT(*) FROM video_likes WHERE video_id = ?", videoId));
    }

    @DeleteMapping("/videos/{videoId}/like")
    public Map<String, Object> unlikeVideo(
            @PathVariable long videoId,
            Authentication authentication) {

        long actorId = currentUserId(authentication);
        requireVideo(videoId);
        jdbc.update("DELETE FROM video_likes WHERE video_id = ? AND user_id = ?", videoId, actorId);
        return Map.of("success", true, "liked", false,
                "likesCount", count("SELECT COUNT(*) FROM video_likes WHERE video_id = ?", videoId));
    }

    // VIDEO COMMENTS -------------------------------------------------------

    @GetMapping("/videos/{videoId}/comments")
    public List<Map<String, Object>> getComments(
            @PathVariable long videoId,
            Authentication authentication) {

        currentUserId(authentication);
        requireVideo(videoId);
        return jdbc.query(
                "SELECT c.id, c.video_id, c.comment_text, c.created_at, u.id AS user_id, u.username " +
                        "FROM video_comments c JOIN users u ON u.id = c.user_id " +
                        "WHERE c.video_id = ? ORDER BY c.created_at ASC LIMIT 200",
                (rs, row) -> commentRow(rs), videoId);
    }

    @PostMapping("/videos/{videoId}/comments")
    @Transactional
    public Map<String, Object> addComment(
            @PathVariable long videoId,
            @RequestBody CommentRequest request,
            Authentication authentication) {

        long actorId = currentUserId(authentication);
        long ownerId = requireVideo(videoId);
        String commentText = request == null || request.commentText() == null
                ? "" : request.commentText().trim();
        if (commentText.isEmpty() || commentText.length() > 1000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A comment must contain between 1 and 1000 characters.");
        }

        Long commentId = jdbc.queryForObject(
                "INSERT INTO video_comments (video_id, user_id, comment_text) " +
                        "VALUES (?, ?, ?) RETURNING id",
                Long.class, videoId, actorId, commentText);
        createNotification(ownerId, actorId, "COMMENT", videoId, commentId);

        String actorUsername = jdbc.queryForObject(
                "SELECT username FROM users WHERE id = ?", String.class, actorId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", true);
        result.put("id", commentId);
        result.put("videoId", videoId);
        result.put("userId", actorId);
        result.put("username", actorUsername);
        result.put("commentText", commentText);
        result.put("createdAt", jdbc.queryForObject(
                "SELECT created_at::text FROM video_comments WHERE id = ?", String.class, commentId));
        return result;
    }

    @DeleteMapping("/videos/{videoId}/comments/{commentId}")
    public Map<String, Object> deleteComment(
            @PathVariable long videoId,
            @PathVariable long commentId,
            Authentication authentication) {

        long actorId = currentUserId(authentication);
        int deleted = jdbc.update(
                "DELETE FROM video_comments WHERE id = ? AND video_id = ? AND user_id = ?",
                commentId, videoId, actorId);
        if (deleted == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "Comment not found or you do not have permission to delete it.");
        }
        return Map.of("success", true, "deleted", true);
    }

    // NOTIFICATIONS --------------------------------------------------------

    @GetMapping("/notifications")
    public List<Map<String, Object>> getNotifications(Authentication authentication) {

        long userId = currentUserId(authentication);
        return jdbc.query(
                "SELECT n.id, n.notification_type, n.video_id, n.comment_id, n.is_read, " +
                        "n.created_at, u.username AS actor_username, c.comment_text " +
                        "FROM notifications n " +
                        "JOIN users u ON u.id = n.actor_id " +
                        "LEFT JOIN video_comments c ON c.id = n.comment_id " +
                        "WHERE n.recipient_id = ? ORDER BY n.created_at DESC LIMIT 100",
                (rs, row) -> notificationRow(rs), userId);
    }

    @PostMapping("/notifications/{notificationId}/read")
    public Map<String, Object> markNotificationRead(
            @PathVariable long notificationId,
            Authentication authentication) {

        long userId = currentUserId(authentication);
        int updated = jdbc.update(
                "UPDATE notifications SET is_read = TRUE WHERE id = ? AND recipient_id = ?",
                notificationId, userId);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Notification not found.");
        }
        return Map.of("success", true, "read", true);
    }

    @PostMapping("/notifications/read-all")
    public Map<String, Object> markAllNotificationsRead(Authentication authentication) {

        long userId = currentUserId(authentication);
        int updated = jdbc.update(
                "UPDATE notifications SET is_read = TRUE WHERE recipient_id = ? AND is_read = FALSE",
                userId);
        return Map.of("success", true, "updated", updated);
    }

    // HELPERS --------------------------------------------------------------

    private long currentUserId(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please log in first.");
        }
        try {
            Long id = jdbc.queryForObject(
                    "SELECT id FROM users WHERE LOWER(username) = LOWER(?)",
                    Long.class, authentication.getName());
            if (id == null) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Account not found.");
            }
            return id;
        } catch (EmptyResultDataAccessException ex) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Account not found.");
        }
    }

    private long findUserId(String username) {
        if (username == null || username.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Username is required.");
        }
        try {
            Long id = jdbc.queryForObject(
                    "SELECT id FROM users WHERE LOWER(username) = LOWER(?)",
                    Long.class, username.trim());
            if (id == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found.");
            }
            return id;
        } catch (EmptyResultDataAccessException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found.");
        }
    }

    private long requireVideo(long videoId) {
        try {
            Long ownerId = jdbc.queryForObject(
                    "SELECT u.id FROM videos v JOIN users u " +
                            "ON LOWER(u.username) = LOWER(v.username) WHERE v.id = ?",
                    Long.class, videoId);
            if (ownerId == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Video not found.");
            }
            return ownerId;
        } catch (EmptyResultDataAccessException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Video not found.");
        }
    }

    private long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }

    private void createNotification(long recipientId, long actorId, String type,
                                    Long videoId, Long commentId) {
        if (recipientId == actorId) {
            return;
        }
        jdbc.update(
                "INSERT INTO notifications " +
                        "(recipient_id, actor_id, notification_type, video_id, comment_id) " +
                        "VALUES (?, ?, ?, ?, ?)",
                recipientId, actorId, type, videoId, commentId);
    }

    private Map<String, Object> personRow(ResultSet rs) throws SQLException {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", rs.getLong("id"));
        row.put("username", rs.getString("username"));
        row.put("createdAt", timestampText(rs.getTimestamp("created_at")));
        return row;
    }

    private Map<String, Object> commentRow(ResultSet rs) throws SQLException {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", rs.getLong("id"));
        row.put("videoId", rs.getLong("video_id"));
        row.put("userId", rs.getLong("user_id"));
        row.put("username", rs.getString("username"));
        row.put("commentText", rs.getString("comment_text"));
        row.put("createdAt", timestampText(rs.getTimestamp("created_at")));
        return row;
    }

    private Map<String, Object> notificationRow(ResultSet rs) throws SQLException {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", rs.getLong("id"));
        row.put("type", rs.getString("notification_type"));
        row.put("actorUsername", rs.getString("actor_username"));
        long videoId = rs.getLong("video_id");
        row.put("videoId", rs.wasNull() ? null : videoId);
        long commentId = rs.getLong("comment_id");
        row.put("commentId", rs.wasNull() ? null : commentId);
        row.put("commentText", rs.getString("comment_text"));
        row.put("isRead", rs.getBoolean("is_read"));
        row.put("createdAt", timestampText(rs.getTimestamp("created_at")));
        return row;
    }

    private String timestampText(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant().toString();
    }

    public record CommentRequest(String commentText) {}
}
