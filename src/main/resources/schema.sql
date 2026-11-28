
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


-- 7. DATABASE TABLE VERIFICATION
SELECT table_name
FROM information_schema.tables
WHERE table_schema = 'public'
ORDER BY table_name;
