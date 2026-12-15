
-- =====================================================
-- SNAPWORLD DATABASE SCHEMA
-- PostgreSQL / Railway
-- =====================================================

-- 1. USERS
CREATE TABLE IF NOT EXISTS users (
    id BIGSERIAL PRIMARY KEY,
    username VARCHAR(100) NOT NULL,
    email VARCHAR(254) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    phone_number VARCHAR(20) NOT NULL,
    phone_verified BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_users_username_lower
    ON users (LOWER(username));

CREATE UNIQUE INDEX IF NOT EXISTS idx_users_email_lower
    ON users (LOWER(email));

CREATE UNIQUE INDEX IF NOT EXISTS idx_users_phone_number
    ON users (phone_number);


-- 2. PHONE VERIFICATIONS
CREATE TABLE IF NOT EXISTS phone_verifications (
    id BIGSERIAL PRIMARY KEY,
    phone_number VARCHAR(20) NOT NULL UNIQUE,
    code_hash VARCHAR(255) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    verified_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);


-- 3. MESSAGES
CREATE TABLE IF NOT EXISTS messages (
    id BIGSERIAL PRIMARY KEY,
    sender_username VARCHAR(100) NOT NULL,
    receiver_username VARCHAR(100) NOT NULL,
    message_text TEXT NOT NULL,
    sent_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_messages_sender
    ON messages (sender_username);

CREATE INDEX IF NOT EXISTS idx_messages_receiver
    ON messages (receiver_username);

CREATE INDEX IF NOT EXISTS idx_messages_sent_at
    ON messages (sent_at);


-- 4. INVITATION REFERENCE CODES
CREATE TABLE IF NOT EXISTS reference_codes (
    id BIGSERIAL PRIMARY KEY,
    code_hash VARCHAR(64) NOT NULL UNIQUE,

    created_by BIGINT NOT NULL
        REFERENCES users(id) ON DELETE CASCADE,

    redeemed_by BIGINT
        REFERENCES users(id) ON DELETE SET NULL,

    expires_at TIMESTAMPTZ NOT NULL,
    redeemed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT chk_reference_code_not_self_redeemed
        CHECK (redeemed_by IS NULL OR redeemed_by <> created_by),

    CONSTRAINT chk_reference_code_redemption
        CHECK (redeemed_by IS NULL OR redeemed_at IS NOT NULL)
);

CREATE INDEX IF NOT EXISTS idx_reference_codes_created_by
    ON reference_codes (created_by);

CREATE INDEX IF NOT EXISTS idx_reference_codes_expires_at
    ON reference_codes (expires_at);

CREATE INDEX IF NOT EXISTS idx_reference_codes_redeemed_by
    ON reference_codes (redeemed_by);


-- 5. SECURE LOGIN SESSIONS
CREATE TABLE IF NOT EXISTS user_sessions (
    id BIGSERIAL PRIMARY KEY,

    user_id BIGINT NOT NULL
        REFERENCES users(id) ON DELETE CASCADE,

    token_hash VARCHAR(64) NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ NOT NULL,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_user_sessions_user_id
    ON user_sessions(user_id);

CREATE INDEX IF NOT EXISTS idx_user_sessions_expires_at
    ON user_sessions(expires_at);


-- 6. SNAPWORLD MATCH REFERENCES
CREATE TABLE IF NOT EXISTS match_references (
    id BIGSERIAL PRIMARY KEY,
    reference_code VARCHAR(40) NOT NULL UNIQUE,
    home_team VARCHAR(100) NOT NULL,
    away_team VARCHAR(100) NOT NULL,

    created_by BIGINT NOT NULL
        REFERENCES users(id) ON DELETE CASCADE,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT chk_different_match_teams
        CHECK (LOWER(home_team) <> LOWER(away_team))
);

CREATE INDEX IF NOT EXISTS idx_match_references_created_by
    ON match_references(created_by);

CREATE INDEX IF NOT EXISTS idx_match_references_created_at
    ON match_references(created_at);


-- 7. SNAPWORLD FRIEND REQUESTS
CREATE TABLE IF NOT EXISTS friend_requests (
    id BIGSERIAL PRIMARY KEY,

    requester_id BIGINT NOT NULL
        REFERENCES users(id) ON DELETE CASCADE,

    recipient_id BIGINT NOT NULL
        REFERENCES users(id) ON DELETE CASCADE,

    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    responded_at TIMESTAMPTZ,

    CONSTRAINT chk_friend_request_different_users
        CHECK (requester_id <> recipient_id),

    CONSTRAINT chk_friend_request_status
        CHECK (status IN ('PENDING', 'ACCEPTED', 'DECLINED'))
);

CREATE INDEX IF NOT EXISTS idx_friend_requests_recipient
    ON friend_requests(recipient_id, status);

CREATE INDEX IF NOT EXISTS idx_friend_requests_requester
    ON friend_requests(requester_id, status);

CREATE INDEX IF NOT EXISTS idx_friend_requests_created
    ON friend_requests(created_at);


-- 8. SNAPWORLD FRIENDSHIPS
CREATE TABLE IF NOT EXISTS friendships (
    id BIGSERIAL PRIMARY KEY,

    user_one_id BIGINT NOT NULL
        REFERENCES users(id) ON DELETE CASCADE,

    user_two_id BIGINT NOT NULL
        REFERENCES users(id) ON DELETE CASCADE,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT chk_friendship_different_users
        CHECK (user_one_id < user_two_id),

    CONSTRAINT uq_friendship_pair
        UNIQUE (user_one_id, user_two_id)
);

CREATE INDEX IF NOT EXISTS idx_friendships_user_one
    ON friendships(user_one_id);

CREATE INDEX IF NOT EXISTS idx_friendships_user_two
    ON friendships(user_two_id);

CREATE INDEX IF NOT EXISTS idx_friendships_created
    ON friendships(created_at);


-- 9. SNAPWORLD FOOTBALL MATCH COLLECTIONS
-- One collection contains multiple football fixtures.

CREATE TABLE IF NOT EXISTS match_collections (
    id BIGSERIAL PRIMARY KEY,

    reference_code VARCHAR(40) NOT NULL UNIQUE,

    title VARCHAR(120) NOT NULL,

    created_by BIGINT NOT NULL
        REFERENCES users(id) ON DELETE CASCADE,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_match_collections_created_by
    ON match_collections(created_by);

CREATE INDEX IF NOT EXISTS idx_match_collections_created_at
    ON match_collections(created_at);


-- 10. SNAPWORLD MATCH COLLECTION ITEMS
-- Each row represents one football fixture in a collection.

CREATE TABLE IF NOT EXISTS match_collection_items (
    id BIGSERIAL PRIMARY KEY,

    collection_id BIGINT NOT NULL
        REFERENCES match_collections(id) ON DELETE CASCADE,

    match_id VARCHAR(100) NOT NULL,

    competition VARCHAR(120) NOT NULL DEFAULT '',

    home_team VARCHAR(100) NOT NULL,

    away_team VARCHAR(100) NOT NULL,

    kickoff VARCHAR(80) NOT NULL DEFAULT '',

    match_status VARCHAR(40) NOT NULL DEFAULT '',

    score VARCHAR(40) NOT NULL DEFAULT '',

    sort_order INTEGER NOT NULL DEFAULT 0,

    CONSTRAINT chk_collection_different_teams
        CHECK (LOWER(home_team) <> LOWER(away_team))
);

CREATE INDEX IF NOT EXISTS idx_match_collection_items_collection
    ON match_collection_items(collection_id);

CREATE INDEX IF NOT EXISTS idx_match_collection_items_match_id
    ON match_collection_items(match_id);

CREATE INDEX IF NOT EXISTS idx_match_collection_items_sort
    ON match_collection_items(collection_id, sort_order);


-- =====================================================
-- END OF SNAPWORLD DATABASE SCHEMA
-- =====================================================
-- SNAPWORLD social features: append this to schema.sql or run once on Railway PostgreSQL.
-- video_id intentionally has no FK because the videos table is created by the Video JPA entity.

CREATE TABLE IF NOT EXISTS follows (
    id BIGSERIAL PRIMARY KEY,
    follower_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    following_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_follow_different_users CHECK (follower_id <> following_id),
    CONSTRAINT uq_follow_pair UNIQUE (follower_id, following_id)
);
CREATE INDEX IF NOT EXISTS idx_follows_follower ON follows(follower_id);
CREATE INDEX IF NOT EXISTS idx_follows_following ON follows(following_id);
CREATE INDEX IF NOT EXISTS idx_follows_created_at ON follows(created_at);

CREATE TABLE IF NOT EXISTS video_likes (
    id BIGSERIAL PRIMARY KEY,
    video_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_video_like UNIQUE (video_id, user_id)
);
CREATE INDEX IF NOT EXISTS idx_video_likes_video ON video_likes(video_id);
CREATE INDEX IF NOT EXISTS idx_video_likes_user ON video_likes(user_id);

CREATE TABLE IF NOT EXISTS video_comments (
    id BIGSERIAL PRIMARY KEY,
    video_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    comment_text TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_video_comment_length CHECK (CHAR_LENGTH(comment_text) BETWEEN 1 AND 1000)
);
CREATE INDEX IF NOT EXISTS idx_video_comments_video_created
    ON video_comments(video_id, created_at);
CREATE INDEX IF NOT EXISTS idx_video_comments_user ON video_comments(user_id);

CREATE TABLE IF NOT EXISTS notifications (
    id BIGSERIAL PRIMARY KEY,
    recipient_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    actor_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    notification_type VARCHAR(20) NOT NULL,
    video_id BIGINT,
    comment_id BIGINT REFERENCES video_comments(id) ON DELETE SET NULL,
    is_read BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_notification_type CHECK (notification_type IN ('FOLLOW', 'LIKE', 'COMMENT')),
    CONSTRAINT chk_notification_not_self CHECK (recipient_id <> actor_id)
);
CREATE INDEX IF NOT EXISTS idx_notifications_recipient_created
    ON notifications(recipient_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_notifications_unread
    ON notifications(recipient_id, is_read);


-- SNAPWORLD free coins and virtual gifts schema additions.
-- Safe to run more than once. No existing user, video, like or comment rows are deleted.

CREATE TABLE IF NOT EXISTS user_wallets (
    user_id BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    coin_balance BIGINT NOT NULL DEFAULT 0 CHECK (coin_balance >= 0),
    lifetime_earned BIGINT NOT NULL DEFAULT 0 CHECK (lifetime_earned >= 0),
    lifetime_spent BIGINT NOT NULL DEFAULT 0 CHECK (lifetime_spent >= 0),
    gift_coins_received BIGINT NOT NULL DEFAULT 0 CHECK (gift_coins_received >= 0),
    gifts_received_count BIGINT NOT NULL DEFAULT 0 CHECK (gifts_received_count >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS daily_coin_claims (
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    claim_date DATE NOT NULL DEFAULT CURRENT_DATE,
    coins_awarded INTEGER NOT NULL CHECK (coins_awarded > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, claim_date)
);

CREATE TABLE IF NOT EXISTS coin_transactions (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    amount BIGINT NOT NULL,
    transaction_type VARCHAR(40) NOT NULL,
    description VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_coin_transactions_user_created
    ON coin_transactions(user_id, created_at DESC);

CREATE TABLE IF NOT EXISTS virtual_gifts (
    id BIGSERIAL PRIMARY KEY,
    gift_code VARCHAR(40) NOT NULL UNIQUE,
    gift_name VARCHAR(80) NOT NULL,
    emoji VARCHAR(20) NOT NULL,
    coin_cost INTEGER NOT NULL CHECK (coin_cost > 0),
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO virtual_gifts (gift_code, gift_name, emoji, coin_cost, is_active)
VALUES
    ('rose', 'Rose', '🌹', 10, TRUE),
    ('heart', 'Heart', '❤️', 25, TRUE),
    ('star', 'Star', '⭐', 50, TRUE),
    ('crown', 'Crown', '👑', 100, TRUE),
    ('rocket', 'Rocket', '🚀', 250, TRUE)
ON CONFLICT (gift_code) DO NOTHING;

CREATE TABLE IF NOT EXISTS video_gifts (
    id BIGSERIAL PRIMARY KEY,
    video_id BIGINT NOT NULL,
    sender_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    recipient_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    gift_id BIGINT NOT NULL REFERENCES virtual_gifts(id),
    quantity INTEGER NOT NULL DEFAULT 1 CHECK (quantity > 0),
    coins_spent BIGINT NOT NULL CHECK (coins_spent > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (sender_id <> recipient_id)
);

CREATE INDEX IF NOT EXISTS idx_video_gifts_video_created
    ON video_gifts(video_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_video_gifts_recipient_created
    ON video_gifts(recipient_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_video_gifts_sender_created
    ON video_gifts(sender_id, created_at DESC);
