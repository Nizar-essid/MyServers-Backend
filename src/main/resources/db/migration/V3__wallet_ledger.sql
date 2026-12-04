-- Wallet ledger (plan finding B5): every movement of a balance is recorded with its reason and what
-- it refers to. users.balance stays as the running total and must always equal the sum of entries.

CREATE TABLE wallet_entries (
    id             BIGINT         NOT NULL AUTO_INCREMENT,
    user_id        INTEGER        NOT NULL,
    amount         DECIMAL(14, 3) NOT NULL,
    balance_after  DECIMAL(14, 3) NOT NULL,
    kind           VARCHAR(30)    NOT NULL,
    reference_type VARCHAR(30)    NULL,
    reference_id   BIGINT         NULL,
    description    VARCHAR(500)   NULL,
    admin_id       INTEGER        NULL,
    created_at     DATETIME(6)    NOT NULL,
    PRIMARY KEY (id),
    KEY idx_wallet_entries_user (user_id, created_at),
    CONSTRAINT fk_wallet_entries_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_wallet_entries_admin FOREIGN KEY (admin_id) REFERENCES users (id)
) ENGINE = InnoDB;

-- Balances become exact amounts in dinars with millimes; FLOAT values are rounded to 3 decimals
-- (12.30000019 becomes 12.300).
ALTER TABLE users MODIFY balance DECIMAL(14, 3) NOT NULL;

-- The balance of every customer when the ledger starts.
INSERT INTO wallet_entries (user_id, amount, balance_after, kind, description, created_at)
SELECT id, balance, balance, 'OPENING', 'Solde à l''ouverture du journal', CURRENT_TIMESTAMP(6)
FROM users
WHERE dtype <> 'ADMIN' OR balance <> 0;

-- The legacy user_balances mirror drifted from the real balance before the hotfixes (top-ups read it,
-- purchases never updated it); it now shows the balance customers actually spend.
UPDATE user_balances ub
    JOIN users u ON u.id = ub.user_id
SET ub.balance = u.balance, ub.last_updated = CURRENT_TIMESTAMP(6)
WHERE ABS(ub.balance - u.balance) >= 0.0005;
