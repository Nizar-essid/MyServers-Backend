-- Create server_access table for controlling which user groups can access servers
CREATE TABLE IF NOT EXISTS server_access (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_group_id BIGINT NOT NULL UNIQUE,
    has_access BOOLEAN NOT NULL DEFAULT TRUE,
    date_creation DATETIME NOT NULL,
    latest_update DATETIME,
    FOREIGN KEY (user_group_id) REFERENCES user_groups(id) ON DELETE CASCADE
);

