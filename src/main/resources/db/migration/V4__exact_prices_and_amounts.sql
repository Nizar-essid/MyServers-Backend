-- Prices, costs, the top-up history and discount percentages become exact decimals, like balances
-- in V3. They were FLOAT columns: 12.3 was stored as 12.30000019, sums drifted, and a price could fail
-- to match itself in a query. MySQL rounds each FLOAT to 3 decimals here (12.30000019 becomes 12.300).

-- A discount above 100% always counted as 100%; DECIMAL(6,3) keeps values up to 999.999.
UPDATE user_groups SET discount_percentage = 100 WHERE discount_percentage > 100;
UPDATE group_server_discounts SET discount_percentage = 100 WHERE discount_percentage > 100;
UPDATE user_server_discounts SET discount_percentage = 100 WHERE discount_percentage > 100;
UPDATE subscriptions SET discount_percentage = 100 WHERE discount_percentage > 100;

ALTER TABLE code
    MODIFY price DECIMAL(14, 3) NULL,
    MODIFY cost DECIMAL(14, 3) NULL;

ALTER TABLE servers
    MODIFY price DECIMAL(14, 3) NULL;

ALTER TABLE subscriptions
    MODIFY price_after_discount DECIMAL(14, 3) NULL,
    MODIFY discount_percentage DECIMAL(6, 3) NULL;

ALTER TABLE on_demand_requests
    MODIFY price DECIMAL(14, 3) NOT NULL,
    MODIFY price_after_discount DECIMAL(14, 3) NULL;

ALTER TABLE products
    MODIFY price DECIMAL(14, 3) NOT NULL;

ALTER TABLE group_prices
    MODIFY price DECIMAL(14, 3) NOT NULL;

ALTER TABLE user_prices
    MODIFY price DECIMAL(14, 3) NOT NULL;

ALTER TABLE balance_change_history
    MODIFY amount DECIMAL(14, 3) NOT NULL,
    MODIFY previous_balance DECIMAL(14, 3) NOT NULL,
    MODIFY new_balance DECIMAL(14, 3) NOT NULL;

ALTER TABLE user_balances
    MODIFY balance DECIMAL(14, 3) NOT NULL,
    MODIFY total_deposited DECIMAL(14, 3) NOT NULL,
    MODIFY total_spent DECIMAL(14, 3) NOT NULL;

ALTER TABLE user_groups
    MODIFY discount_percentage DECIMAL(6, 3) NULL;

ALTER TABLE group_server_discounts
    MODIFY discount_percentage DECIMAL(6, 3) NOT NULL;

ALTER TABLE user_server_discounts
    MODIFY discount_percentage DECIMAL(6, 3) NOT NULL;
