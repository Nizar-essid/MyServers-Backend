-- Product access groups: restrict specific products to selected users
CREATE TABLE IF NOT EXISTS product_access_groups (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    product_id BIGINT NOT NULL,
    name VARCHAR(255) NOT NULL,
    date_creation DATETIME NOT NULL,
    latest_update DATETIME,
    FOREIGN KEY (product_id) REFERENCES products(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS product_access_group_users (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    group_id BIGINT NOT NULL,
    user_id INTEGER NOT NULL,
    date_creation DATETIME NOT NULL,
    FOREIGN KEY (group_id) REFERENCES product_access_groups(id) ON DELETE CASCADE,
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    UNIQUE KEY uk_product_access_group_user (group_id, user_id)
);

CREATE INDEX idx_product_access_groups_product ON product_access_groups(product_id);
CREATE INDEX idx_product_access_group_users_user ON product_access_group_users(user_id);
