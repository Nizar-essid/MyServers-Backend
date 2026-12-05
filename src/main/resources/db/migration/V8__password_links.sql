-- Links sent by e-mail to choose a password: SETUP when an administrator creates an account (or sends a
-- new link), RESET after "forgot password". Only the SHA-256 of the token is stored; a link works once,
-- until it expires, and issuing a new one ends the earlier ones of the same account. Accounts with
-- two-factor authentication also need a code from their app: failed codes are counted per link.
CREATE TABLE password_links (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id INT NOT NULL,
    purpose VARCHAR(10) NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    used_at DATETIME(6) NULL,
    failed_codes INT NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_password_links_token UNIQUE (token_hash),
    CONSTRAINT fk_password_links_user FOREIGN KEY (user_id) REFERENCES users (id),
    INDEX ix_password_links_user (user_id, used_at)
) ENGINE = InnoDB;

-- The previous reset tokens (signed JWTs kept in clear next to each account) are no longer used.
ALTER TABLE users DROP COLUMN password_reset_token;
