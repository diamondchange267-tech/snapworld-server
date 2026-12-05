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

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/messages")
public class MessageController {

    private final JdbcTemplate jdbc;

    public MessageController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---------------------------------------------------------------------
    // USER DIRECTORY
    // ---------------------------------------------------------------------

    @GetMapping("/users")
    public List<UserSearchResponse> searchUsers(
            @RequestParam(defaultValue = "") String query,
            Authentication authentication) {

        long me = currentUserId(authentication);
        String q = query == null ? "" : query.trim();

        if (q.length() < 2) {
            return List.of();
        }

        return jdbc.query("""
            SELECT u.username,
                   COALESCE(p.last_seen_at, TIMESTAMPTZ 'epoch') AS last_seen_at
            FROM users u
            LEFT JOIN user_presence p ON p.user_id = u.id
            WHERE u.id <> ?
              AND LOWER(u.username) LIKE LOWER(?)
            ORDER BY u.username
            LIMIT 30
            """,
                (rs, n) -> {
                    Timestamp last = rs.getTimestamp("last_seen_at");
                    Instant lastSeen = last == null ? Instant.EPOCH : last.toInstant();
                    return new UserSearchResponse(
                            rs.getString("username"),
                            lastSeen,
                            lastSeen.isAfter(Instant.now().minusSeconds(90))
                    );
                }, me, "%" + q + "%");
    }

    // ---------------------------------------------------------------------
    // PRIVATE CONVERSATIONS
    // ---------------------------------------------------------------------

    @PostMapping("/conversations/direct")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public ConversationResponse openDirectConversation(
            @Valid @RequestBody DirectConversationRequest request,
            Authentication authentication) {

        long me = currentUserId(authentication);
        long other = userIdByUsername(request.username());

        if (me == other) {
            throw badRequest("You cannot start a conversation with yourself.");
        }

        long low = Math.min(me, other);
        long high = Math.max(me, other);

        jdbc.update("""
            INSERT INTO conversations
                (conversation_type, created_by, direct_user_low_id,
                 direct_user_high_id, created_at, updated_at)
            VALUES ('DIRECT', ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            ON CONFLICT (direct_user_low_id, direct_user_high_id) DO NOTHING
            """, me, low, high);

        Long conversationId = jdbc.queryForObject("""
            SELECT id FROM conversations
            WHERE conversation_type = 'DIRECT'
              AND direct_user_low_id = ?
              AND direct_user_high_id = ?
            """, Long.class, low, high);

        addMemberIfMissing(conversationId, me, "OWNER");
        addMemberIfMissing(conversationId, other, "MEMBER");

        return conversationById(conversationId, me);
    }

    @GetMapping("/conversations")
    public List<ConversationResponse> listConversations(Authentication authentication) {
        long me = currentUserId(authentication);

        return jdbc.query("""
            SELECT c.id,
                   c.conversation_type,
                   c.title,
                   c.updated_at,
                   CASE
                     WHEN c.conversation_type = 'DIRECT' THEN other_user.username
                     ELSE c.title
                   END AS display_name,
                   CASE
                     WHEN c.conversation_type = 'DIRECT' THEN other_user.username
                     ELSE NULL
                   END AS other_username,
                   last_msg.body AS last_message,
                   last_msg.created_at AS last_message_at,
                   COALESCE(unread.unread_count, 0) AS unread_count,
                   other_presence.last_seen_at AS other_last_seen
            FROM conversations c
            JOIN conversation_members mine
              ON mine.conversation_id = c.id
             AND mine.user_id = ?
             AND mine.deleted_at IS NULL
            LEFT JOIN conversation_members other_member
              ON other_member.conversation_id = c.id
             AND other_member.user_id <> ?
             AND c.conversation_type = 'DIRECT'
            LEFT JOIN users other_user ON other_user.id = other_member.user_id
            LEFT JOIN user_presence other_presence
              ON other_presence.user_id = other_member.user_id
            LEFT JOIN LATERAL (
                SELECT m.body, m.created_at
                FROM conversation_messages m
                LEFT JOIN conversation_message_deletions d
                  ON d.message_id = m.id AND d.user_id = ?
                WHERE m.conversation_id = c.id
                  AND d.message_id IS NULL
                ORDER BY m.created_at DESC, m.id DESC
                LIMIT 1
            ) last_msg ON TRUE
            LEFT JOIN LATERAL (
                SELECT COUNT(*) AS unread_count
                FROM conversation_messages m
                WHERE m.conversation_id = c.id
                  AND m.sender_id <> ?
                  AND m.deleted_for_everyone_at IS NULL
                  AND m.created_at > COALESCE(mine.last_read_at, TIMESTAMPTZ 'epoch')
            ) unread ON TRUE
            ORDER BY COALESCE(last_msg.created_at, c.updated_at) DESC, c.id DESC
            LIMIT 200
            """,
                (rs, n) -> {
                    Timestamp updated = rs.getTimestamp("updated_at");
                    Timestamp lastAt = rs.getTimestamp("last_message_at");
                    Timestamp otherSeen = rs.getTimestamp("other_last_seen");
                    Instant seen = otherSeen == null ? Instant.EPOCH : otherSeen.toInstant();
                    return new ConversationResponse(
                            rs.getLong("id"),
                            rs.getString("conversation_type"),
                            rs.getString("display_name"),
                            rs.getString("other_username"),
                            rs.getString("last_message"),
                            lastAt == null ? null : lastAt.toInstant(),
                            updated == null ? null : updated.toInstant(),
                            rs.getInt("unread_count"),
                            otherSeen != null && seen.isAfter(Instant.now().minusSeconds(90))
                    );
                }, me, me, me, me);
    }

    @GetMapping("/conversations/{conversationId}")
    public ConversationResponse getConversation(
            @PathVariable long conversationId,
            Authentication authentication) {
        long me = currentUserId(authentication);
        requireMember(conversationId, me);
        return conversationById(conversationId, me);
    }

    // ---------------------------------------------------------------------
    // GROUP CONVERSATIONS
    // ---------------------------------------------------------------------

    @PostMapping("/conversations/group")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public ConversationResponse createGroup(
            @Valid @RequestBody GroupConversationRequest request,
            Authentication authentication) {

        long me = currentUserId(authentication);
        LinkedHashSet<String> names = request.usernames().stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .collect(Collectors.toCollection(LinkedHashSet::new));

        if (names.size() < 2 || names.size() > 49) {
            throw badRequest("A group needs 2 to 49 other members.");
        }

        List<Long> memberIds = new ArrayList<>();
        memberIds.add(me);
        for (String name : names) {
            long id = userIdByUsername(name);
            if (id == me) continue;
            if (!memberIds.contains(id)) memberIds.add(id);
        }

        if (memberIds.size() < 3) {
            throw badRequest("A group needs at least three different accounts, including you.");
        }

        Long groupId = jdbc.queryForObject("""
            INSERT INTO conversations
                (conversation_type, title, created_by, created_at, updated_at)
            VALUES ('GROUP', ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            RETURNING id
            """, Long.class, request.title().trim(), me);

        for (Long memberId : memberIds) {
            addMemberIfMissing(groupId, memberId, memberId == me ? "OWNER" : "MEMBER");
        }

        insertSystemMessage(groupId, me, "Group created.");
        return conversationById(groupId, me);
    }

    @PostMapping("/conversations/{conversationId}/members")
    @Transactional
    public ConversationResponse addGroupMembers(
            @PathVariable long conversationId,
            @Valid @RequestBody AddMembersRequest request,
            Authentication authentication) {

        long me = currentUserId(authentication);
        requireGroupAdmin(conversationId, me);

        for (String username : request.usernames()) {
            long id = userIdByUsername(username);
            addMemberIfMissing(conversationId, id, "MEMBER");
        }
        return conversationById(conversationId, me);
    }

    // ---------------------------------------------------------------------
    // MESSAGES
    // ---------------------------------------------------------------------

    @GetMapping("/conversations/{conversationId}/messages")
    public List<MessageResponse> getConversationMessages(
            @PathVariable long conversationId,
            @RequestParam(defaultValue = "0") long beforeId,
            @RequestParam(defaultValue = "100") int limit,
            Authentication authentication) {

        long me = currentUserId(authentication);
        requireMember(conversationId, me);
        int safeLimit = Math.max(1, Math.min(limit, 200));

        List<MessageResponse> rows = jdbc.query("""
            SELECT m.id, m.conversation_id, sender.username AS sender_username,
                   m.body, m.message_type, m.created_at,
                   m.deleted_for_everyone_at
            FROM conversation_messages m
            JOIN users sender ON sender.id = m.sender_id
            LEFT JOIN conversation_message_deletions d
              ON d.message_id = m.id AND d.user_id = ?
            WHERE m.conversation_id = ?
              AND m.id > ?
              AND d.message_id IS NULL
            ORDER BY m.created_at ASC, m.id ASC
            LIMIT ?
            """,
                (rs, n) -> {
                    Timestamp created = rs.getTimestamp("created_at");
                    Timestamp deleted = rs.getTimestamp("deleted_for_everyone_at");
                    boolean isDeleted = deleted != null;
                    return new MessageResponse(
                            rs.getLong("id"),
                            rs.getLong("conversation_id"),
                            rs.getString("sender_username"),
                            isDeleted ? "This message was deleted." : rs.getString("body"),
                            rs.getString("message_type"),
                            created == null ? null : created.toInstant(),
                            isDeleted
                    );
                }, me, conversationId, beforeId, safeLimit);

        return rows;
    }

    @PostMapping("/conversations/{conversationId}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public MessageResponse sendConversationMessage(
            @PathVariable long conversationId,
            @Valid @RequestBody SendMessageRequest request,
            Authentication authentication) {

        long me = currentUserId(authentication);
        requireMember(conversationId, me);

        String body = request.messageText().trim();
        if (body.isEmpty()) throw badRequest("Message cannot be empty.");

        Long id = jdbc.queryForObject("""
            INSERT INTO conversation_messages
                (conversation_id, sender_id, body, message_type, created_at)
            VALUES (?, ?, ?, 'TEXT', CURRENT_TIMESTAMP)
            RETURNING id
            """, Long.class, conversationId, me, body);

        jdbc.update("""
            UPDATE conversations
            SET updated_at = CURRENT_TIMESTAMP
            WHERE id = ?
            """, conversationId);

        return messageById(id, me);
    }

    @PostMapping("/conversations/{conversationId}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markConversationRead(
            @PathVariable long conversationId,
            Authentication authentication) {

        long me = currentUserId(authentication);
        requireMember(conversationId, me);
        jdbc.update("""
            UPDATE conversation_members
            SET last_read_at = CURRENT_TIMESTAMP
            WHERE conversation_id = ? AND user_id = ?
            """, conversationId, me);
    }

    @DeleteMapping("/messages/{messageId}")
    @Transactional
    public Map<String, Object> deleteMessage(
            @PathVariable long messageId,
            @RequestParam(defaultValue = "me") String scope,
            Authentication authentication) {

        long me = currentUserId(authentication);
        MessageOwner owner = jdbc.query("""
            SELECT conversation_id, sender_id
            FROM conversation_messages
            WHERE id = ?
            """, (rs, n) -> new MessageOwner(
                        rs.getLong("conversation_id"), rs.getLong("sender_id")
                ), messageId).stream().findFirst()
                .orElseThrow(() -> notFound("Message not found."));

        requireMember(owner.conversationId(), me);

        if ("everyone".equalsIgnoreCase(scope)) {
            if (owner.senderId() != me) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Only the sender can delete this message for everyone.");
            }
            jdbc.update("""
                UPDATE conversation_messages
                SET deleted_for_everyone_at = CURRENT_TIMESTAMP,
                    body = ''
                WHERE id = ?
                """, messageId);
        } else if ("me".equalsIgnoreCase(scope)) {
            jdbc.update("""
                INSERT INTO conversation_message_deletions (message_id, user_id)
                VALUES (?, ?)
                ON CONFLICT (message_id, user_id) DO NOTHING
                """, messageId, me);
        } else {
            throw badRequest("scope must be 'me' or 'everyone'.");
        }

        return Map.of("success", true, "scope", scope);
    }

    // ---------------------------------------------------------------------
    // PRESENCE
    // ---------------------------------------------------------------------

    @PostMapping("/presence/heartbeat")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void heartbeat(Authentication authentication) {
        long me = currentUserId(authentication);
        jdbc.update("""
            INSERT INTO user_presence (user_id, last_seen_at)
            VALUES (?, CURRENT_TIMESTAMP)
            ON CONFLICT (user_id)
            DO UPDATE SET last_seen_at = CURRENT_TIMESTAMP
            """, me);
    }

    @GetMapping("/presence/{username}")
    public PresenceResponse getPresence(
            @PathVariable String username,
            Authentication authentication) {

        currentUserId(authentication);
        long id = userIdByUsername(username);

        List<Timestamp> values = jdbc.query("""
            SELECT last_seen_at FROM user_presence WHERE user_id = ?
            """, (rs, n) -> rs.getTimestamp("last_seen_at"), id);

        Instant lastSeen = values.isEmpty() || values.get(0) == null
                ? Instant.EPOCH : values.get(0).toInstant();

        return new PresenceResponse(
                username,
                lastSeen.isAfter(Instant.now().minusSeconds(90)),
                lastSeen
        );
    }

    // ---------------------------------------------------------------------
    // LEGACY ROUTES: keep the existing desktop InboxScreen compatible while
    // it is being switched to the conversation-ID endpoints above.
    // ---------------------------------------------------------------------

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public LegacyMessageResponse sendLegacyMessage(
            @Valid @RequestBody LegacyMessageRequest request,
            Authentication authentication) {

        long me = currentUserId(authentication);
        long other = userIdByUsername(request.receiverUsername());
        if (me == other) throw badRequest("You cannot message yourself.");

        long low = Math.min(me, other);
        long high = Math.max(me, other);
        jdbc.update("""
            INSERT INTO conversations
                (conversation_type, created_by, direct_user_low_id,
                 direct_user_high_id, created_at, updated_at)
            VALUES ('DIRECT', ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            ON CONFLICT (direct_user_low_id, direct_user_high_id) DO NOTHING
            """, me, low, high);

        Long conversationId = jdbc.queryForObject("""
            SELECT id FROM conversations
            WHERE direct_user_low_id = ? AND direct_user_high_id = ?
            """, Long.class, low, high);

        addMemberIfMissing(conversationId, me, "OWNER");
        addMemberIfMissing(conversationId, other, "MEMBER");

        Long messageId = jdbc.queryForObject("""
            INSERT INTO conversation_messages
                (conversation_id, sender_id, body, message_type, created_at)
            VALUES (?, ?, ?, 'TEXT', CURRENT_TIMESTAMP)
            RETURNING id
            """, Long.class, conversationId, me, request.messageText().trim());

        jdbc.update("UPDATE conversations SET updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                conversationId);

        return legacyMessageById(messageId);
    }

    @GetMapping
    public List<LegacyMessageResponse> getLegacyMessages(
            @RequestParam String otherUsername,
            Authentication authentication) {

        long me = currentUserId(authentication);
        long other = userIdByUsername(otherUsername);

        List<Long> ids = jdbc.query("""
            SELECT id FROM conversations
            WHERE conversation_type = 'DIRECT'
              AND direct_user_low_id = ?
              AND direct_user_high_id = ?
            """, (rs, n) -> rs.getLong("id"),
                Math.min(me, other), Math.max(me, other));

        if (ids.isEmpty()) return List.of();

        long conversationId = ids.get(0);
        requireMember(conversationId, me);

        return jdbc.query("""
            SELECT m.id, sender.username AS sender_username,
                   receiver.username AS receiver_username,
                   m.body, m.created_at
            FROM conversation_messages m
            JOIN users sender ON sender.id = m.sender_id
            JOIN conversations c ON c.id = m.conversation_id
            JOIN conversation_members receiver_member
              ON receiver_member.conversation_id = c.id
             AND receiver_member.user_id <> m.sender_id
            JOIN users receiver ON receiver.id = receiver_member.user_id
            WHERE m.conversation_id = ?
              AND c.conversation_type = 'DIRECT'
              AND m.deleted_for_everyone_at IS NULL
              AND NOT EXISTS (
                SELECT 1 FROM conversation_message_deletions d
                WHERE d.message_id = m.id AND d.user_id = ?
              )
            ORDER BY m.created_at ASC, m.id ASC
            LIMIT 200
            """,
                (rs, n) -> new LegacyMessageResponse(
                        rs.getLong("id"),
                        rs.getString("sender_username"),
                        rs.getString("receiver_username"),
                        rs.getString("body"),
                        rs.getTimestamp("created_at").toInstant()
                ), conversationId, me);
    }

    // ---------------------------------------------------------------------
    // HELPERS
    // ---------------------------------------------------------------------

    private long currentUserId(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || auth.getName() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "Please sign in to use SNAPWORLD messages.");
        }
        return userIdByUsername(auth.getName());
    }

    private long userIdByUsername(String username) {
        if (username == null || username.isBlank()) {
            throw badRequest("Username is required.");
        }
        List<Long> ids = jdbc.query("""
            SELECT id FROM users WHERE LOWER(username) = LOWER(?)
            """, (rs, n) -> rs.getLong("id"), username.trim());

        if (ids.isEmpty()) throw notFound("SNAPWORLD user was not found.");
        return ids.get(0);
    }

    private void addMemberIfMissing(long conversationId, long userId, String role) {
        jdbc.update("""
            INSERT INTO conversation_members
                (conversation_id, user_id, member_role, joined_at)
            VALUES (?, ?, ?, CURRENT_TIMESTAMP)
            ON CONFLICT (conversation_id, user_id) DO NOTHING
            """, conversationId, userId, role);
    }

    private void requireMember(long conversationId, long userId) {
        Integer count = jdbc.queryForObject("""
            SELECT COUNT(*) FROM conversation_members
            WHERE conversation_id = ? AND user_id = ? AND deleted_at IS NULL
            """, Integer.class, conversationId, userId);

        if (count == null || count == 0) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "You are not a member of this conversation.");
        }
    }

    private void requireGroupAdmin(long conversationId, long userId) {
        Integer count = jdbc.queryForObject("""
            SELECT COUNT(*)
            FROM conversations c
            JOIN conversation_members cm ON cm.conversation_id = c.id
            WHERE c.id = ?
              AND c.conversation_type = 'GROUP'
              AND cm.user_id = ?
              AND cm.member_role IN ('OWNER', 'ADMIN')
              AND cm.deleted_at IS NULL
            """, Integer.class, conversationId, userId);

        if (count == null || count == 0) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Only group owners or admins can add members.");
        }
    }

    private ConversationResponse conversationById(long id, long me) {
        return jdbc.query("""
            SELECT c.id, c.conversation_type, c.title, c.updated_at,
                   CASE WHEN c.conversation_type = 'DIRECT'
                        THEN other_user.username ELSE c.title END AS display_name,
                   CASE WHEN c.conversation_type = 'DIRECT'
                        THEN other_user.username ELSE NULL END AS other_username
            FROM conversations c
            JOIN conversation_members mine
              ON mine.conversation_id = c.id AND mine.user_id = ?
            LEFT JOIN conversation_members other_member
              ON other_member.conversation_id = c.id
             AND other_member.user_id <> ?
             AND c.conversation_type = 'DIRECT'
            LEFT JOIN users other_user ON other_user.id = other_member.user_id
            WHERE c.id = ?
            """, (rs, n) -> new ConversationResponse(
                        rs.getLong("id"),
                        rs.getString("conversation_type"),
                        rs.getString("display_name"),
                        rs.getString("other_username"),
                        null, null,
                        rs.getTimestamp("updated_at") == null ? null
                                : rs.getTimestamp("updated_at").toInstant(),
                        0, false
                ), me, me, id).stream().findFirst()
                .orElseThrow(() -> notFound("Conversation not found."));
    }

    private MessageResponse messageById(long id, long me) {
        return jdbc.query("""
            SELECT m.id, m.conversation_id, u.username, m.body,
                   m.message_type, m.created_at, m.deleted_for_everyone_at
            FROM conversation_messages m
            JOIN users u ON u.id = m.sender_id
            WHERE m.id = ?
            """, (rs, n) -> new MessageResponse(
                        rs.getLong("id"),
                        rs.getLong("conversation_id"),
                        rs.getString("username"),
                        rs.getString("body"),
                        rs.getString("message_type"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("deleted_for_everyone_at") != null
                ), id).stream().findFirst()
                .orElseThrow(() -> notFound("Message not found."));
    }

    private LegacyMessageResponse legacyMessageById(long id) {
        return jdbc.query("""
            SELECT m.id, sender.username AS sender_username,
                   receiver.username AS receiver_username,
                   m.body, m.created_at
            FROM conversation_messages m
            JOIN users sender ON sender.id = m.sender_id
            JOIN conversations c ON c.id = m.conversation_id
            JOIN conversation_members cm
              ON cm.conversation_id = c.id AND cm.user_id <> m.sender_id
            JOIN users receiver ON receiver.id = cm.user_id
            WHERE m.id = ?
            """, (rs, n) -> new LegacyMessageResponse(
                        rs.getLong("id"),
                        rs.getString("sender_username"),
                        rs.getString("receiver_username"),
                        rs.getString("body"),
                        rs.getTimestamp("created_at").toInstant()
                ), id).stream().findFirst()
                .orElseThrow(() -> notFound("Message not found."));
    }

    private void insertSystemMessage(long conversationId, long senderId, String body) {
        jdbc.update("""
            INSERT INTO conversation_messages
                (conversation_id, sender_id, body, message_type, created_at)
            VALUES (?, ?, ?, 'SYSTEM', CURRENT_TIMESTAMP)
            """, conversationId, senderId, body);
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }

    public record DirectConversationRequest(
            @NotBlank @Size(max = 100) String username
    ) {}

    public record GroupConversationRequest(
            @NotBlank @Size(max = 100) String title,
            @Size(min = 2, max = 49) List<@NotBlank @Size(max = 100) String> usernames
    ) {}

    public record AddMembersRequest(
            @Size(min = 1, max = 49) List<@NotBlank @Size(max = 100) String> usernames
    ) {}

    public record SendMessageRequest(
            @NotBlank @Size(max = 5000) String messageText
    ) {}

    public record LegacyMessageRequest(
            @NotBlank @Size(max = 100) String receiverUsername,
            @NotBlank @Size(max = 5000) String messageText
    ) {}

    public record ConversationResponse(
            long id, String type, String displayName, String username,
            String lastMessage, Instant lastMessageAt, Instant updatedAt,
            int unreadCount, boolean online
    ) {}

    public record MessageResponse(
            long id, long conversationId, String senderUsername,
            String messageText, String messageType, Instant sentAt,
            boolean deleted
    ) {}

    public record LegacyMessageResponse(
            long id, String senderUsername, String receiverUsername,
            String messageText, Instant sentAt
    ) {}

    public record UserSearchResponse(
            String username, Instant lastSeenAt, boolean online
    ) {}

    public record PresenceResponse(
            String username, boolean online, Instant lastSeenAt
    ) {}

    private record MessageOwner(long conversationId, long senderId) {}
}
