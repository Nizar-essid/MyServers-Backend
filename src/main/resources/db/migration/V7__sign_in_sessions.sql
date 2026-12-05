-- Sign-ins of the v2 app. The browser keeps a refresh token in an HttpOnly cookie; only its SHA-256 is
-- stored. Each refresh replaces the token (the previous one is kept a few seconds for tabs refreshing at
-- the same time); presenting an older one again means it was stolen, and the sign-in is revoked.
-- Access tokens carry the id of their sign-in, so revoking one (sign-out, password change, account
-- disabled or deleted) takes effect on the next request.
CREATE TABLE sign_in_sessions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id INT NOT NULL,
    audience VARCHAR(10) NOT NULL,
    remember_me BIT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    last_used_at DATETIME(6) NOT NULL,
    revoked_at DATETIME(6) NULL,
    revoked_reason VARCHAR(20) NULL,
    user_agent VARCHAR(200) NULL,
    token_hash VARCHAR(64) NOT NULL,
    token_expires_at DATETIME(6) NOT NULL,
    previous_token_hash VARCHAR(64) NULL,
    rotated_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_sign_in_sessions_token UNIQUE (token_hash),
    CONSTRAINT fk_sign_in_sessions_user FOREIGN KEY (user_id) REFERENCES users (id),
    INDEX ix_sign_in_sessions_previous (previous_token_hash),
    INDEX ix_sign_in_sessions_user (user_id, revoked_at)
) ENGINE = InnoDB;
