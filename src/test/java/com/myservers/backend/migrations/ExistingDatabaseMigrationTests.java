package com.myservers.backend.migrations;

import com.myservers.backend.notifications.enums.NotificationType;
import com.myservers.backend.notifications.repositories.NotificationRepository;
import com.myservers.backend.security.auth.entities.Admin;
import com.myservers.backend.security.auth.entities.Role;
import com.myservers.backend.security.auth.entities.User;
import com.myservers.backend.security.auth.repositories.UserRepository;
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
                                "(3, 'ADMIN', 'admin@example.com', 'Ad', 'Min', 'x', 0, 1, 0, 0, 'ADMIN', NOW())," +
                                // Written by an older backend: the entity's default type names (V9).
                                "(4, 'User', 'old@example.com', 'Old', 'C', 'x', 0, 1, 0, 0, 'USER', NOW())," +
                                "(5, 'Admin', 'old-admin@example.com', 'Old', 'A', 'x', 0, 1, 0, 0, 'ADMIN', NOW())," +
                                "(6, 'User', 'promoted@example.com', 'Pro', 'M', 'x', 0, 1, 0, 0, 'ADMIN', NOW())",
                        // Counters behind the rows (V10): Hibernate would hand out 2 for an account, 1 for a purchase.
                        "UPDATE users_seq SET next_val = 51",
                        "INSERT INTO subscriptions (id_subscription, verification_code, state, purchaser_id_user, date_creation) VALUES " +
                                "(120, 'v', 'COMPLETED', 1, NOW())",
                        "INSERT INTO user_balances (user_id, balance, total_deposited, total_spent, is_active, last_updated) VALUES (1, 99, 99, 0, 1, NOW())",
                        // A notification delivered twice to the same account.
                        "INSERT INTO notifications (id, title, content, type, display_type, target_type, created_at, expires_at) VALUES " +
                                "(1, 'Welcome', 'Hello', 'SYSTEM_ANNOUNCEMENT', 'DROPDOWN_NOTIFICATION', 'ALL_USERS', NOW(), DATE_ADD(NOW(), INTERVAL 5 DAY))",
                        "INSERT INTO notification_recipients (notification_id, user_id, is_read, received_at, read_at) VALUES " +
                                "(1, 1, 1, NOW(), NOW()), (1, 1, 0, NOW(), NULL), (1, 2, 0, NOW(), NULL)",
                        // Prices, costs, a top-up and discounts stored as FLOAT.
                        "INSERT INTO servers (id, name_serv, state, active, price, server_type, date_creation) VALUES " +
                                "(1, 'Codes', 1, 1, NULL, 'CODE_BASED', NOW()), (2, 'On demand', 1, 1, 15.5, 'ONDEMAND', NOW())",
                        "INSERT INTO code (id, code_value, price, cost, subscription_duration, state, origin_server_id, date_creation) VALUES " +
                                "(1, 'x', 12.3, 7.1, 12, 'AVAILABLE', 1, NOW()), (2, 'y', 12.3, NULL, 12, 'AVAILABLE', 1, NOW())",
                        "INSERT INTO balance_change_history (user_id, amount, previous_balance, new_balance, change_type, payment_status, is_active, change_date) " +
                                "VALUES (2, 0.1, 0, 0.1, 'ADD', 'PAID', 1, NOW())",
                        "INSERT INTO user_groups (id, name, discount_percentage, is_active, date_creation) VALUES " +
                                "(1, 'Resellers', 12.5, 1, NOW()), (2, 'Typo', 150, 1, NOW())");
        DATABASE.register(registry);
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private com.myservers.backend.users.services.WalletService walletService;
    @Autowired private com.myservers.backend.servers.repositories.CodeRepository codeRepository;

    @Test
    void existingDatabaseIsBaselinedThenMigrated() {
        List<String> versions = jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success = 1 ORDER BY installed_rank", String.class);
        assertThat(versions).startsWith("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11");
        // V11: accounts already there have not seen the welcome guide yet.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE onboarded_at IS NOT NULL", Integer.class)).isZero();
        // V8: password links replace the reset tokens kept in clear next to each account.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()"
                + " AND TABLE_NAME = 'users' AND COLUMN_NAME = 'password_reset_token'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM password_links", Integer.class)).isZero();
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
        assertThat(jdbc.queryForList("SELECT user_id FROM wallet_entries WHERE kind = 'OPENING' AND user_id <= 3 ORDER BY user_id", Integer.class))
                .containsExactly(1, 2);
        assertThat(jdbc.queryForObject("SELECT amount FROM wallet_entries WHERE user_id = 1", java.math.BigDecimal.class))
                .isEqualByComparingTo("12.3");
        assertThat(walletService.mismatches()).isEmpty();
    }

    @Test
    void pricesCostsAndDiscountsBecomeExact() {
        assertThat(jdbc.queryForList("SELECT DISTINCT DATA_TYPE FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() " +
                "AND COLUMN_NAME IN ('price', 'cost', 'amount', 'price_after_discount', 'discount_percentage', 'total_spent')", String.class))
                .containsExactly("decimal");
        assertThat(jdbc.queryForObject("SELECT price FROM code WHERE id = 1", java.math.BigDecimal.class)).isEqualByComparingTo("12.300");
        assertThat(jdbc.queryForObject("SELECT cost FROM code WHERE id = 1", java.math.BigDecimal.class)).isEqualByComparingTo("7.100");
        assertThat(jdbc.queryForObject("SELECT cost FROM code WHERE id = 2", java.math.BigDecimal.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT price FROM servers WHERE id = 2", java.math.BigDecimal.class)).isEqualByComparingTo("15.5");
        assertThat(jdbc.queryForObject("SELECT amount FROM balance_change_history WHERE user_id = 2", java.math.BigDecimal.class)).isEqualByComparingTo("0.1");
        assertThat(jdbc.queryForList("SELECT discount_percentage FROM user_groups ORDER BY id", java.math.BigDecimal.class))
                .usingElementComparator(java.math.BigDecimal::compareTo).containsExactly(new java.math.BigDecimal("12.5"), new java.math.BigDecimal("100"));
        // The FLOAT price now matches itself in a query (the stock lookup of a purchase).
        assertThat(codeRepository.findByOriginServer_IdAndSubscriptionDurationAndPriceAndStateOrderByDateCreationAsc(
                1L, 12, new java.math.BigDecimal("12.3"), com.myservers.backend.servers.entities.CodeState.AVAILABLE, org.springframework.data.domain.PageRequest.of(0, 5)))
                .hasSize(2);
    }

    @Test
    void codeValuesHoldLongEncryptedCodes() {
        assertThat(jdbc.queryForObject("SELECT CHARACTER_MAXIMUM_LENGTH FROM information_schema.COLUMNS " +
                "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'code' AND COLUMN_NAME = 'code_value'", Long.class)).isEqualTo(8192L);
        assertThat(jdbc.queryForObject("SELECT code_value FROM code WHERE id = 1", String.class)).isEqualTo("x");
    }

    @Test
    void legacyBalanceMirrorShowsTheRealBalance() {
        assertThat(jdbc.queryForObject("SELECT balance FROM user_balances WHERE user_id = 1", Double.class)).isEqualTo(12.3);
    }

    @Test
    void accountsWithAnOldTypeNameCanBeReadAgain() {
        assertThat(jdbc.queryForList("SELECT CONCAT(id, ':', dtype) FROM users ORDER BY id", String.class))
                .containsExactly("1:", "2:", "3:ADMIN", "4:", "5:ADMIN", "6:ADMIN");
        // Every account loads, as the users screen, the dashboard and the notifications do.
        assertThat(userRepository.findAll()).extracting(u -> u.getId() + ":" + (u instanceof Admin ? "admin" : "customer"))
                .containsExactlyInAnyOrder("1:customer", "2:customer", "3:admin", "4:customer", "5:admin", "6:admin");
    }

    @Test
    void newAccountsAndPurchasesGetNumbersNotInUse() {
        assertThat(jdbc.queryForObject("SELECT next_val FROM users_seq", Long.class)).isEqualTo(6 + 51L);
        assertThat(jdbc.queryForObject("SELECT next_val FROM subscriptions_seq", Long.class)).isEqualTo(120 + 51L);

        Integer id = userRepository.save(User.builder().email("new@example.com").firstname("New").password("x")
                .role(Role.USER).state(true).balance(java.math.BigDecimal.ZERO).date_creation(new java.util.Date()).build()).getId();
        try {
            assertThat(id).isGreaterThan(6);
        } finally {
            jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
    }

    @Test
    void duplicateDeliveriesAreRemovedKeepingTheOldestRow() {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification_recipients WHERE user_id = 1", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT is_read FROM notification_recipients WHERE user_id = 1", Boolean.class)).isTrue();
    }
}
