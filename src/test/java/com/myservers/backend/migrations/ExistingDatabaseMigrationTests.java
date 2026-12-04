package com.myservers.backend.migrations;

import com.myservers.backend.notifications.enums.NotificationType;
import com.myservers.backend.notifications.repositories.NotificationRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An existing database shaped like production: created by Hibernate before migrations existed, with
 * the columns changed by hand since and some data. Flyway records it as the baseline and migrates it;
 * Hibernate must then accept the schema.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = MigrationDatabase.URL_VARIABLE, matches = ".+")
class ExistingDatabaseMigrationTests {

    private static final MigrationDatabase DATABASE = new MigrationDatabase("ms_migration_existing");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        DATABASE.recreate()
                .runScript("/db/migration/V1__baseline.sql")
                .run(
                        // Hand-made changes found in db/legacy (V3, V7, V8).
                        "ALTER TABLE notifications MODIFY type VARCHAR(50) NOT NULL",
                        "ALTER TABLE categories MODIFY type VARCHAR(20) NOT NULL DEFAULT 'SERVER'",
                        "ALTER TABLE quote_requests MODIFY status VARCHAR(50) NOT NULL DEFAULT 'PENDING'",
                        // Customers with balances stored as FLOAT.
                        "INSERT INTO users (id, dtype, email, firstname, lastname, password, balance, state, mfa_enabled, telephone, role, date_creation) VALUES " +
                                "(1, '', 'ada@example.com', 'Ada', 'L', 'x', 12.3, 1, 0, 0, 'USER', NOW())," +
                                "(2, '', 'bob@example.com', 'Bob', 'K', 'x', 0.1, 1, 0, 0, 'USER', NOW())," +
                                "(3, 'ADMIN', 'admin@example.com', 'Ad', 'Min', 'x', 0, 1, 0, 0, 'ADMIN', NOW())",
                        "UPDATE users_seq SET next_val = 51",
                        "INSERT INTO user_balances (user_id, balance, total_deposited, total_spent, is_active, last_updated) VALUES (1, 99, 99, 0, 1, NOW())",
                        // A notification delivered twice to the same account.
                        "INSERT INTO notifications (id, title, content, type, display_type, target_type, created_at, expires_at) VALUES " +
                                "(1, 'Welcome', 'Hello', 'SYSTEM_ANNOUNCEMENT', 'DROPDOWN_NOTIFICATION', 'ALL_USERS', NOW(), DATE_ADD(NOW(), INTERVAL 5 DAY))",
                        "INSERT INTO notification_recipients (notification_id, user_id, is_read, received_at, read_at) VALUES " +
                                "(1, 1, 1, NOW(), NOW()), (1, 1, 0, NOW(), NULL), (1, 2, 0, NOW(), NULL)");
        DATABASE.register(registry);
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private com.myservers.backend.users.services.WalletService walletService;

    @Test
    void existingDatabaseIsBaselinedThenMigrated() {
        List<String> versions = jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success = 1 ORDER BY installed_rank", String.class);
        assertThat(versions).startsWith("1", "2", "3");
        assertThat(jdbc.queryForObject("SELECT type FROM flyway_schema_history WHERE version = '1'", String.class))
                .isEqualTo("BASELINE");
    }

    @Test
    void enumColumnsAreTextAndKeepTheirValues() {
        String type = jdbc.queryForObject(
                "SELECT DATA_TYPE FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'users' AND COLUMN_NAME = 'role'",
                String.class);
        assertThat(type).isEqualTo("varchar");
        assertThat(notificationRepository.findById(1L).orElseThrow().getType()).isEqualTo(NotificationType.SYSTEM_ANNOUNCEMENT);
    }

    @Test
    void balancesBecomeExactAndOpenTheLedger() {
        assertThat(jdbc.queryForObject("SELECT balance FROM users WHERE id = 1", java.math.BigDecimal.class)).isEqualByComparingTo("12.300");
        assertThat(jdbc.queryForObject("SELECT balance FROM users WHERE id = 2", java.math.BigDecimal.class)).isEqualByComparingTo("0.100");
        assertThat(jdbc.queryForList("SELECT user_id FROM wallet_entries WHERE kind = 'OPENING' ORDER BY user_id", Integer.class))
                .containsExactly(1, 2);
        assertThat(jdbc.queryForObject("SELECT amount FROM wallet_entries WHERE user_id = 1", java.math.BigDecimal.class))
                .isEqualByComparingTo("12.3");
        assertThat(walletService.mismatches()).isEmpty();
    }

    @Test
    void legacyBalanceMirrorShowsTheRealBalance() {
        assertThat(jdbc.queryForObject("SELECT balance FROM user_balances WHERE user_id = 1", Double.class)).isEqualTo(12.3);
    }

    @Test
    void duplicateDeliveriesAreRemovedKeepingTheOldestRow() {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification_recipients WHERE user_id = 1", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT is_read FROM notification_recipients WHERE user_id = 1", Boolean.class)).isTrue();
    }
}
