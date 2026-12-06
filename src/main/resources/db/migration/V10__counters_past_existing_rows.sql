-- Accounts and purchases take their numbers from a counter table. Hibernate reserves them in blocks of
-- 50, starting 49 below the value it reads. Rows written without the counter (older backends, imported
-- data) left it behind the numbers in use, so creating an account reused an existing number and failed.
-- Each counter moves past the highest number in use by a block; it never moves back, and a counter
-- of an empty table is left as it is. A missing counter row is added (the MAX query is wrapped: an
-- aggregate answers one row even when WHERE rules everything out).

INSERT INTO users_seq (next_val)
SELECT top.next_val FROM (SELECT COALESCE(MAX(id), 0) + 51 AS next_val FROM users) top
WHERE NOT EXISTS (SELECT 1 FROM users_seq);

UPDATE users_seq
SET next_val = (SELECT COALESCE(MAX(id), 0) + 51 FROM users)
WHERE next_val IS NULL OR next_val < (SELECT MAX(id) + 51 FROM users);

INSERT INTO subscriptions_seq (next_val)
SELECT top.next_val FROM (SELECT COALESCE(MAX(id_subscription), 0) + 51 AS next_val FROM subscriptions) top
WHERE NOT EXISTS (SELECT 1 FROM subscriptions_seq);

UPDATE subscriptions_seq
SET next_val = (SELECT COALESCE(MAX(id_subscription), 0) + 51 FROM subscriptions)
WHERE next_val IS NULL OR next_val < (SELECT MAX(id_subscription) + 51 FROM subscriptions);
