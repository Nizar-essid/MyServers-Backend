-- 1. Enum columns become plain text.
--    Hibernate created MySQL ENUM columns, which must be altered every time a value is added in the
--    code; ddl-auto=update never did that, so inserting a new value failed ("Data truncated").
--    Some columns were already changed by hand (notifications.type, categories.type,
--    quote_requests.status). MODIFY works whichever of the two types a column has; values are kept.

ALTER TABLE applications MODIFY category VARCHAR(255) NOT NULL;

ALTER TABLE balance_change_history
    MODIFY change_type VARCHAR(255) NOT NULL,
    MODIFY payment_status VARCHAR(255) NOT NULL;

ALTER TABLE categories MODIFY `type` VARCHAR(20) NOT NULL;

ALTER TABLE code MODIFY state VARCHAR(255) NULL;

ALTER TABLE notifications
    MODIFY display_type VARCHAR(255) NOT NULL,
    MODIFY target_type VARCHAR(255) NOT NULL,
    MODIFY `type` VARCHAR(255) NOT NULL;

ALTER TABLE on_demand_requests MODIFY status VARCHAR(255) NULL;

ALTER TABLE quote_requests MODIFY status VARCHAR(255) NOT NULL;

ALTER TABLE servers MODIFY server_type VARCHAR(255) NULL;

ALTER TABLE subscriptions MODIFY state VARCHAR(255) NULL;

ALTER TABLE users MODIFY role VARCHAR(255) NULL;

-- 2. One delivery row per notification and account (the oldest row keeps its read state).

DELETE FROM notification_recipients
WHERE id NOT IN (
    SELECT keep_id FROM (
        SELECT MIN(id) AS keep_id FROM notification_recipients GROUP BY notification_id, user_id
    ) AS keep_rows
);

ALTER TABLE notification_recipients
    ADD CONSTRAINT uk_notification_recipient UNIQUE (notification_id, user_id);
