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
