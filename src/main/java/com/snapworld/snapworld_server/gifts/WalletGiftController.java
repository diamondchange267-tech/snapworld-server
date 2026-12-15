package com.snapworld.snapworld_server.gifts;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/gifts")
public class WalletGiftController {

    private static final int DAILY_REWARD_COINS = 25;

    private final JdbcTemplate jdbc;

    public WalletGiftController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/wallet")
    @Transactional
    public ResponseEntity<?> getWallet(Authentication authentication) {
        try {
            long userId = currentUserId(authentication);
            ensureWallet(userId);
            return ResponseEntity.ok(walletResponse(userId));
        } catch (Exception ex) {
            return error(HttpStatus.UNAUTHORIZED, "Please log in again to view your wallet.");
        }
    }

    @GetMapping("/catalog")
    public ResponseEntity<?> getCatalog() {
        List<Map<String, Object>> gifts = jdbc.query(
                """
                SELECT gift_code AS "giftCode",
                       gift_name AS "giftName",
                       emoji,
                       coin_cost AS "coinCost"
                FROM virtual_gifts
                WHERE is_active = TRUE
                ORDER BY coin_cost ASC
                """,
                (rs, rowNum) -> Map.of(
                        "giftCode", rs.getString("giftCode"),
                        "giftName", rs.getString("giftName"),
                        "emoji", rs.getString("emoji"),
                        "coinCost", rs.getInt("coinCost")
                )
        );
        return ResponseEntity.ok(Map.of("success", true, "gifts", gifts));
    }

    @PostMapping("/daily-reward")
    @Transactional
    public ResponseEntity<?> claimDailyReward(Authentication authentication) {
        try {
            long userId = currentUserId(authentication);
            ensureWallet(userId);

            List<Integer> claims = jdbc.query(
                    """
                    INSERT INTO daily_coin_claims(user_id, claim_date, coins_awarded)
                    VALUES (?, CURRENT_DATE, ?)
                    ON CONFLICT (user_id, claim_date) DO NOTHING
                    RETURNING coins_awarded
                    """,
                    (rs, rowNum) -> rs.getInt("coins_awarded"),
                    userId, DAILY_REWARD_COINS
            );

            if (claims.isEmpty()) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                        "success", false,
                        "message", "You have already claimed today's free coins. Come back tomorrow."
                ));
            }

            int awarded = claims.get(0);
            jdbc.update(
                    """
                    UPDATE user_wallets
                    SET coin_balance = coin_balance + ?,
                        lifetime_earned = lifetime_earned + ?,
                        updated_at = CURRENT_TIMESTAMP
                    WHERE user_id = ?
                    """,
                    awarded, awarded, userId
            );

            jdbc.update(
                    """
                    INSERT INTO coin_transactions(user_id, amount, transaction_type, description)
                    VALUES (?, ?, 'DAILY_REWARD', 'Free daily SNAPWORLD coins')
                    """,
                    userId, awarded
            );

            Map<String, Object> wallet = walletResponse(userId);
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "message", "You received " + awarded + " free coins.",
                    "coinBalance", wallet.get("coinBalance"),
                    "dailyRewardAvailable", wallet.get("dailyRewardAvailable")
            ));
        } catch (Exception ex) {
            return error(HttpStatus.BAD_REQUEST, "The daily coin reward could not be claimed.");
        }
    }

    @PostMapping("/videos/{videoId}/send")
    @Transactional
    public ResponseEntity<?> sendGift(
            @PathVariable long videoId,
            @RequestBody GiftRequest request,
            Authentication authentication) {
        try {
            long senderId = currentUserId(authentication);
            if (request == null || request.giftCode() == null || request.giftCode().isBlank()) {
                return error(HttpStatus.BAD_REQUEST, "Choose a valid gift.");
            }

            List<VideoOwner> owners = jdbc.query(
                    """
                    SELECT u.id, u.username
                    FROM videos v
                    JOIN users u ON LOWER(u.username) = LOWER(v.username)
                    WHERE v.id = ?
                    """,
                    (rs, rowNum) -> new VideoOwner(rs.getLong("id"), rs.getString("username")),
                    videoId
            );
            if (owners.isEmpty()) {
                return error(HttpStatus.NOT_FOUND, "Video not found.");
            }

            VideoOwner owner = owners.get(0);
            if (owner.userId() == senderId) {
                return error(HttpStatus.BAD_REQUEST, "You cannot send a gift to your own video.");
            }

            List<GiftRecord> giftRows = jdbc.query(
                    """
                    SELECT id, gift_code, gift_name, emoji, coin_cost
                    FROM virtual_gifts
                    WHERE gift_code = ? AND is_active = TRUE
                    """,
                    (rs, rowNum) -> new GiftRecord(
                            rs.getLong("id"),
                            rs.getString("gift_code"),
                            rs.getString("gift_name"),
                            rs.getString("emoji"),
                            rs.getInt("coin_cost")
                    ),
                    request.giftCode().trim().toLowerCase()
            );
            if (giftRows.isEmpty()) {
                return error(HttpStatus.BAD_REQUEST, "That gift is not available.");
            }

            GiftRecord gift = giftRows.get(0);
            ensureWallet(senderId);

            // Atomic debit prevents two rapid requests from spending the same coins.
            List<Long> newBalances = jdbc.query(
                    """
                    UPDATE user_wallets
                    SET coin_balance = coin_balance - ?,
                        lifetime_spent = lifetime_spent + ?,
                        updated_at = CURRENT_TIMESTAMP
                    WHERE user_id = ? AND coin_balance >= ?
                    RETURNING coin_balance
                    """,
                    (rs, rowNum) -> rs.getLong("coin_balance"),
                    gift.coinCost(), gift.coinCost(), senderId, gift.coinCost()
            );

            if (newBalances.isEmpty()) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                        "success", false,
                        "message", "Not enough coins. Claim your free daily coins in your wallet."
                ));
            }

            ensureWallet(owner.userId());
            jdbc.update(
                    """
                    INSERT INTO video_gifts
                        (video_id, sender_id, recipient_id, gift_id, quantity, coins_spent)
                    VALUES (?, ?, ?, ?, 1, ?)
                    """,
                    videoId, senderId, owner.userId(), gift.id(), gift.coinCost()
            );

            jdbc.update(
                    """
                    UPDATE user_wallets
                    SET gift_coins_received = gift_coins_received + ?,
                        gifts_received_count = gifts_received_count + 1,
                        updated_at = CURRENT_TIMESTAMP
                    WHERE user_id = ?
                    """,
                    gift.coinCost(), owner.userId()
            );

            jdbc.update(
                    """
                    INSERT INTO coin_transactions(user_id, amount, transaction_type, description)
                    VALUES (?, ?, 'GIFT_SENT', ?)
                    """,
                    senderId, -gift.coinCost(), "Sent " + gift.giftName() + " to @" + owner.username()
            );

            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "message", gift.giftName() + " sent to @" + owner.username() + ".",
                    "giftName", gift.giftName(),
                    "emoji", gift.emoji(),
                    "coinsSpent", gift.coinCost(),
                    "coinBalance", newBalances.get(0)
            ));
        } catch (Exception ex) {
            return error(HttpStatus.BAD_REQUEST, "The gift could not be sent. Please try again.");
        }
    }

    @GetMapping("/videos/{videoId}/summary")
    public ResponseEntity<?> getVideoGiftSummary(@PathVariable long videoId) {
        Map<String, Object> row = jdbc.queryForMap(
                """
                SELECT COUNT(*) AS gift_count,
                       COALESCE(SUM(coins_spent), 0) AS gift_value
                FROM video_gifts
                WHERE video_id = ?
                """,
                videoId
        );
        return ResponseEntity.ok(Map.of(
                "success", true,
                "giftCount", ((Number) row.get("gift_count")).longValue(),
                "giftValue", ((Number) row.get("gift_value")).longValue()
        ));
    }

    @GetMapping("/received")
    public ResponseEntity<?> getReceivedGifts(Authentication authentication) {
        try {
            long userId = currentUserId(authentication);
            List<Map<String, Object>> gifts = jdbc.query(
                    """
                    SELECT vg.id,
                           vg.video_id AS "videoId",
                           COALESCE(v.title, 'SNAPWORLD video') AS "videoTitle",
                           sender.username AS "senderUsername",
                           gift.gift_name AS "giftName",
                           gift.emoji,
                           vg.coins_spent AS "coinsSpent",
                           vg.created_at AS "createdAt"
                    FROM video_gifts vg
                    JOIN users sender ON sender.id = vg.sender_id
                    JOIN virtual_gifts gift ON gift.id = vg.gift_id
                    LEFT JOIN videos v ON v.id = vg.video_id
                    WHERE vg.recipient_id = ?
                    ORDER BY vg.created_at DESC
                    LIMIT 50
                    """,
                    (rs, rowNum) -> Map.of(
                            "id", rs.getLong("id"),
                            "videoId", rs.getLong("videoId"),
                            "videoTitle", rs.getString("videoTitle"),
                            "senderUsername", rs.getString("senderUsername"),
                            "giftName", rs.getString("giftName"),
                            "emoji", rs.getString("emoji"),
                            "coinsSpent", rs.getLong("coinsSpent"),
                            "createdAt", rs.getTimestamp("createdAt").toInstant().toString()
                    ),
                    userId
            );
            return ResponseEntity.ok(Map.of("success", true, "gifts", gifts));
        } catch (Exception ex) {
            return error(HttpStatus.UNAUTHORIZED, "Please log in again to view received gifts.");
        }
    }

    private Map<String, Object> walletResponse(long userId) {
        Map<String, Object> row = jdbc.queryForMap(
                """
                SELECT coin_balance, gift_coins_received, gifts_received_count
                FROM user_wallets
                WHERE user_id = ?
                """,
                userId
        );
        Boolean dailyAvailable = jdbc.queryForObject(
                """
                SELECT NOT EXISTS (
                    SELECT 1 FROM daily_coin_claims
                    WHERE user_id = ? AND claim_date = CURRENT_DATE
                )
                """,
                Boolean.class,
                userId
        );
        return Map.of(
                "success", true,
                "coinBalance", ((Number) row.get("coin_balance")).longValue(),
                "giftValueReceived", ((Number) row.get("gift_coins_received")).longValue(),
                "giftsReceivedCount", ((Number) row.get("gifts_received_count")).longValue(),
                "dailyRewardAvailable", Boolean.TRUE.equals(dailyAvailable),
                "dailyRewardCoins", DAILY_REWARD_COINS
        );
    }

    private void ensureWallet(long userId) {
        jdbc.update(
                "INSERT INTO user_wallets (user_id) VALUES (?) ON CONFLICT (user_id) DO NOTHING",
                userId
        );
    }

    private long currentUserId(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || "anonymousUser".equals(authentication.getName())) {
            throw new IllegalStateException("Authentication required.");
        }
        Long userId = jdbc.queryForObject(
                "SELECT id FROM users WHERE LOWER(username) = LOWER(?)",
                Long.class,
                authentication.getName()
        );
        if (userId == null) throw new IllegalStateException("User not found.");
        return userId;
    }

    private ResponseEntity<?> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of(
                "success", false,
                "message", message
        ));
    }

    public record GiftRequest(String giftCode) {}
    private record VideoOwner(long userId, String username) {}
    private record GiftRecord(long id, String code, String giftName, String emoji, int coinCost) {}
}
