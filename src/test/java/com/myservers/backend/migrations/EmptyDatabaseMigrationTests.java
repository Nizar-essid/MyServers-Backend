package com.myservers.backend.migrations;

import com.myservers.backend.notifications.entities.Notification;
import com.myservers.backend.notifications.enums.NotificationDisplayType;
import com.myservers.backend.notifications.enums.NotificationTargetType;
import com.myservers.backend.notifications.enums.NotificationType;
import com.myservers.backend.notifications.repositories.NotificationRepository;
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

import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;

/** A new, empty database is created entirely by the migrations, and Hibernate accepts it. */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = MigrationDatabase.URL_VARIABLE, matches = ".+")
class EmptyDatabaseMigrationTests {

    private static final MigrationDatabase DATABASE = new MigrationDatabase("ms_migration_empty");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        DATABASE.recreate().register(registry);
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository userRepository;
    @Autowired private NotificationRepository notificationRepository;

    @Test
    void everyMigrationRunsFromScratch() {
        Integer failed = jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE success = 0", Integer.class);
        Integer baseline = jdbc.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE type = 'BASELINE'", Integer.class);
        assertThat(failed).isZero();
        assertThat(baseline).isZero();
        assertThat(jdbc.queryForObject("SELECT MIN(version) FROM flyway_schema_history", String.class)).isEqualTo("1");
    }

    @Test
    void entitiesCanBeWrittenAndRead() {
        User user = userRepository.save(User.builder().email("new@example.com").firstname("N").lastname("U").password("x")
                .role(Role.USER).state(true).balance(java.math.BigDecimal.ZERO).date_creation(new Date()).build());
        Notification notification = new Notification();
        notification.setTitle("T");
        notification.setContent("C");
        notification.setType(NotificationType.SYSTEM_ANNOUNCEMENT);
        notification.setDisplayType(NotificationDisplayType.DROPDOWN_NOTIFICATION);
        notification.setTargetType(NotificationTargetType.ALL_USERS);
        Long id = notificationRepository.save(notification).getId();
        assertThat(userRepository.findById(user.getId())).isPresent();
        assertThat(notificationRepository.findById(id).orElseThrow().getTargetType()).isEqualTo(NotificationTargetType.ALL_USERS);
    }
}
